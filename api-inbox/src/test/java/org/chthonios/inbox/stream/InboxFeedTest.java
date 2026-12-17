package org.chthonios.inbox.stream;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.chthonios.core.model.inbox.InboxView;
import org.chthonios.core.model.inbox.Notification;
import org.chthonios.inbox.conf.InboxDatabase;
import org.chthonios.inbox.service.InboxService;
import org.chthonios.inbox.store.InboxKey;
import org.chthonios.inbox.store.InboxRetention;
import org.chthonios.inbox.store.InboxStore;
import org.chthonios.inbox.store.Interactions;
import org.chthonios.inbox.stream.InboxFeed.Change;
import org.chthonios.inbox.stream.InboxFeed.InvalidCursor;
import org.chthonios.inbox.stream.InboxFeed.ResetRequired;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import javax.sql.DataSource;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.chthonios.inbox.service.InboxService.Action.*;
import static org.chthonios.inbox.store.InboxKey.Kind.NAMED;
import static org.chthonios.inbox.store.InboxKey.Kind.PERSONAL;
import static org.junit.jupiter.api.Assertions.*;

class InboxFeedTest {
    private static final InboxKey KEY = new InboxKey("one", NAMED, "ops");
    private static final Notification VALUE = new Notification("notice", null, null);
    private static final String SECRET = Base64.getEncoder().encodeToString("x".repeat(32).getBytes());
    private static final InboxRetention.Policy POLICY =
            new InboxRetention.Policy(Duration.ofDays(7), Duration.ofDays(1), List.of());
    private final DataSource h2 = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID());
    private volatile Instant now = Instant.parse("2026-12-17T12:00:00Z");
    private final Clock clock = new Clock() {
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { throw new UnsupportedOperationException(); }
        @Override public Instant instant() { return now; }
    };

    private class Replica {
        final JdbcTemplate jdbc;
        final InboxStore store;
        final InboxService service;
        final InboxCursor cursor;
        final InboxFeed feed;

        Replica(DataSource ds) {
            jdbc = new JdbcTemplate(ds);
            store = new InboxStore(jdbc, clock);
            service = new InboxService(store, new Interactions(jdbc, store, clock), POLICY);
            cursor = new InboxCursor(store, SECRET);
            feed = new InboxFeed(store, service, cursor, new SnapshotReader(store, service, clock, 2), clock);
        }

        UUID deliver() {
            return service.deliver(KEY, VALUE, "verified").id();
        }

        void sweep() {
            new InboxRetention(jdbc, store, clock, POLICY).sweep(now, 100);
        }
    }

    @Test
    void resumeAfterSnapshotBoundary() throws Exception {
        try (var keepAlive = h2.getConnection()) {
            verifyBoundary(h2);
        }
    }

    @Test
    void resumeAfterSnapshotBoundaryPostgres(@TempDir Path temp) throws Exception {
        try (var db = EmbeddedPostgres.builder().setOverrideWorkingDirectory(temp.resolve("bin").toFile())
                .setDataDirectory(temp.resolve("data")).setServerConfig("listen_addresses", "127.0.0.1")
                .setServerConfig("unix_socket_directories", "").start()) {
            verifyBoundary(db.getPostgresDatabase());
        }
    }

    private void verifyBoundary(DataSource ds) throws Exception {
        new InboxDatabase().inboxFlyway(ds);
        var one = new Replica(ds);
        var two = new Replica(ds);
        var original = new ArrayList<UUID>();
        for (int i = 0; i < 5; i++) original.add(one.deliver());
        var other = two.feed.current(KEY, "bob");
        var snapshot = new ArrayList<InboxView>();
        var paused = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var pages = new AtomicInteger();
        String boundary;
        UUID sixth;
        try (var pool = Executors.newSingleThreadExecutor()) {
            var read = pool.submit(() -> one.feed.snapshot(KEY, "alice", snapshot::add, () -> {
                if (pages.incrementAndGet() == 2) {
                    paused.countDown();
                    try {
                        assertTrue(resume.await(10, TimeUnit.SECONDS));
                    } catch (InterruptedException e) {
                        throw new AssertionError(e);
                    }
                }
            }));
            try {
                assertTrue(paused.await(10, TimeUnit.SECONDS));
                assertEquals(2, snapshot.size());
                sixth = two.deliver();
                two.service.act(KEY, "bob", original.getFirst(), ACKNOWLEDGE);
                two.service.act(KEY, "alice", original.getFirst(), DISMISS);
            } finally {
                resume.countDown();
            }
            boundary = read.get(10, TimeUnit.SECONDS);
        }
        var snapshotIds = snapshot.stream().map(v -> v.message().id()).toList();
        assertEquals(5, snapshotIds.size());
        assertEquals(original.reversed(), snapshotIds);
        assertNull(snapshot.getLast().acknowledgment());
        assertEquals(3, pages.get());
        var replay = two.feed.replay(KEY, "alice", boundary, 10);
        var replayedReceipts = replay.changes().stream().filter(c -> c.type().equals("message.received"))
                .map(Change::messageId).toList();
        assertEquals(List.of(sixth), replayedReceipts);
        assertEquals(List.of("message.received", "message.dismissed"), types(replay));
        assertNull(replay.changes().getLast().view());
        var bob = one.feed.replay(KEY, "bob", other, 10);
        boolean otherViewerSawDismissal = types(bob).contains("message.dismissed");
        assertFalse(otherViewerSawDismissal);
        assertEquals(List.of("message.received", "message.acknowledged"), types(bob));
        assertEquals("bob", bob.changes().getLast().view().acknowledgment().actor());
        assertEquals(two.feed.current(KEY, "bob"), bob.next());
        assertThrows(InvalidCursor.class, () -> two.feed.replay(KEY, "bob", boundary, 10));
        now = now.plus(Duration.ofDays(1));
        two.sweep();
        assertThrows(ResetRequired.class, () -> one.feed.replay(KEY, "alice", boundary, 10));
        assertTrue(one.feed.replay(KEY, "alice", replay.next(), 10).changes().isEmpty());
    }

    private List<String> types(InboxFeed.Page page) {
        return page.changes().stream().map(Change::type).toList();
    }

    @Test
    void watermarkAlsoBoundsTheFirstPage() throws Exception {
        try (var keepAlive = h2.getConnection(); var pool = Executors.newSingleThreadExecutor()) {
            new InboxDatabase().inboxFlyway(h2);
            var one = new Replica(h2);
            var two = new Replica(h2);
            var first = one.deliver();
            var before = one.feed.current(KEY, "alice");
            var views = new ArrayList<InboxView>();
            var boundary = one.feed.snapshot(KEY, "alice", views::add, () -> {
                if (views.isEmpty()) CompletableFuture.runAsync(() -> {
                    two.deliver();
                    two.service.act(KEY, "bob", first, ACKNOWLEDGE);
                }, pool).join();
            });
            assertEquals(before, boundary);
            assertEquals(List.of(first), views.stream().map(v -> v.message().id()).toList());
            assertNull(views.getFirst().acknowledgment());
            assertEquals(List.of("message.received", "message.acknowledged"),
                    types(two.feed.replay(KEY, "alice", boundary, 2)));
        }
    }

    @Test
    void shortByteLimitedSnapshotPageStillHasAContinuation() throws Exception {
        try (var keepAlive = h2.getConnection()) {
            new InboxDatabase().inboxFlyway(h2);
            var one = new Replica(h2);
            var value = new Notification("é".repeat(32761), null, null);
            var ids = new ArrayList<UUID>();
            for (int i = 0; i < 65; i++) ids.add(one.service.deliver(KEY, value, "verified").id());
            var feed = new InboxFeed(one.store, one.service, one.cursor,
                    new SnapshotReader(one.store, one.service, clock, 100), clock);
            var actual = new ArrayList<UUID>();
            var pages = new AtomicInteger();
            feed.snapshot(KEY, "alice", v -> actual.add(v.message().id()), pages::incrementAndGet);
            assertEquals(2, pages.get());
            assertEquals(ids.reversed(), actual);
        }
    }

    @Test
    void authenticatedCursorAndLiveOnlyBoundary() throws Exception {
        try (var keepAlive = h2.getConnection()) {
            new InboxDatabase().inboxFlyway(h2);
            var one = new Replica(h2);
            var two = new Replica(h2);
            var genesis = one.feed.current(KEY, "alice");
            assertEquals(0, two.cursor.decode(genesis, KEY, "alice"));
            assertEquals(genesis, two.cursor.encode(KEY, "alice", 0));
            one.deliver();
            var live = one.feed.current(KEY, "alice");
            var id = one.deliver();
            var replay = two.feed.replay(KEY, "alice", live, 1);
            assertEquals(List.of(id), replay.changes().stream().map(Change::messageId).toList());
            assertEquals(replay, one.feed.replay(KEY, "alice", live, 1));
            assertEquals(replay.next(), replay.changes().getFirst().id());
            assertEquals(live, two.cursor.encode(KEY, "alice", 1));
            assertEquals(replay.next(), two.cursor.encode(KEY, "alice", 2));
            var rotated = new InboxCursor(one.store, Base64.getEncoder().encodeToString(new byte[32]));
            assertThrows(InvalidCursor.class, () -> rotated.decode(live, KEY, "alice"));
            assertThrows(InvalidCursor.class, () -> one.cursor.encode(KEY, "alice", 3));
            for (var wrong : List.of(new InboxKey("two", NAMED, "ops"), new InboxKey("one", PERSONAL, "ops"),
                    new InboxKey("one", NAMED, "other")))
                assertThrows(InvalidCursor.class, () -> one.cursor.decode(live, wrong, "alice"));
            var tampered = Base64.getUrlDecoder().decode(live);
            tampered[8] ^= 1;
            for (var invalid : List.of("", live + "=", "??", Base64.getUrlEncoder().withoutPadding().encodeToString(tampered)))
                assertThrows(InvalidCursor.class, () -> one.cursor.decode(invalid, KEY, "alice"));
            // Even a known marker cannot resume beyond the store's high water.
            one.jdbc.update("update inbox set high_water=1");
            assertThrows(InvalidCursor.class, () -> one.cursor.decode(replay.next(), KEY, "alice"));
        }
    }

    @Test
    void outOfOrderPruningInvalidatesEvenAnExistingMarkerBelowTheGap() throws Exception {
        try (var keepAlive = h2.getConnection()) {
            new InboxDatabase().inboxFlyway(h2);
            var one = new Replica(h2);
            one.deliver();
            var earlier = one.feed.current(KEY, "alice");
            now = now.minus(Duration.ofDays(1));
            one.deliver();
            var floor = one.feed.current(KEY, "alice");
            now = now.plus(Duration.ofDays(1));
            var last = one.deliver();
            one.sweep();
            assertEquals(List.of(1L, 3L), one.jdbc.queryForList("select seq from inbox_event order by seq", Long.class));
            assertThrows(ResetRequired.class, () -> one.feed.validate(KEY, "alice", earlier));
            assertThrows(ResetRequired.class, () -> one.cursor.encode(KEY, "alice", 1));
            assertEquals(floor, one.cursor.encode(KEY, "alice", 2));
            assertEquals(last, one.feed.replay(KEY, "alice", floor, 10).changes().getFirst().messageId());
        }
    }

    @Test
    void absentOrWeakKeyDisablesStreamingBeforeAnySnapshot() throws Exception {
        try (var keepAlive = h2.getConnection()) {
            new InboxDatabase().inboxFlyway(h2);
            var one = new Replica(h2);
            for (var secret : List.of("", "not-base64", "YWJj")) {
                var feed = new InboxFeed(one.store, one.service, new InboxCursor(one.store, secret),
                        new SnapshotReader(one.store, one.service, clock, 2), clock);
                assertThrows(InboxFeed.Unavailable.class, () -> feed.snapshot(KEY, "alice", v -> fail()));
                assertThrows(InboxFeed.Unavailable.class, () -> feed.current(KEY, "alice"));
                assertThrows(InboxFeed.Unavailable.class, () -> feed.replay(KEY, "alice", "invalid", 10));
            }
            assertEquals(0, one.jdbc.queryForObject("select count(*) from inbox", Integer.class));
        }
    }

    @Test
    void skipPrivatePositionsRestoreAndRecheckBufferedChanges() throws Exception {
        try (var keepAlive = h2.getConnection()) {
            new InboxDatabase().inboxFlyway(h2);
            var one = new Replica(h2);
            var id = one.deliver();
            var alice = one.feed.current(KEY, "alice");
            var bob = one.feed.current(KEY, "bob");
            one.service.act(KEY, "alice", id, SEEN);
            var seen = one.feed.replay(KEY, "alice", alice, 1).changes().getFirst();
            assertEquals("message.seen", seen.type());
            assertEquals(now, seen.view().seenAt());
            assertThrows(InvalidCursor.class, () -> one.feed.revalidate(KEY, "bob", seen));
            one.service.act(KEY, "alice", id, DISMISS);
            assertTrue(one.feed.revalidate(KEY, "alice", seen).isEmpty());
            var dismissal = one.feed.replay(KEY, "alice", alice, 2).changes().getFirst();
            assertEquals("message.dismissed", dismissal.type());
            assertNull(dismissal.view());
            var skipped = one.feed.replay(KEY, "bob", bob, 2);
            assertTrue(skipped.changes().isEmpty());
            assertNotEquals(bob, skipped.next());
            one.service.act(KEY, "bob", id, ACKNOWLEDGE);
            one.service.act(KEY, "alice", id, RESTORE);
            var restored = one.feed.replay(KEY, "alice", dismissal.id(), 10);
            assertEquals(List.of("message.acknowledged", "message.restored"), types(restored));
            var view = restored.changes().getLast().view();
            assertEquals(now, view.seenAt());
            assertEquals("bob", view.acknowledgment().actor());
            assertNull(view.dismissedAt());
            assertNull(one.feed.replay(KEY, "bob", skipped.next(), 2).changes().getFirst().view().seenAt());
            now = now.plus(Duration.ofDays(7));
            assertFalse(one.feed.active(view));
            assertTrue(one.feed.revalidate(KEY, "alice", dismissal).isEmpty());
            assertTrue(one.feed.revalidate(KEY, "alice", restored.changes().getFirst()).isEmpty());
            assertTrue(one.feed.replay(KEY, "alice", alice, 10).changes().isEmpty());
            one.sweep();
            var removed = one.feed.replay(KEY, "alice", restored.next(), 10);
            assertEquals(List.of("message.expired"), types(removed));
            var tombstone = removed.changes().getFirst();
            assertEquals(id, tombstone.messageId());
            assertNull(tombstone.view());
            assertEquals(tombstone, one.feed.revalidate(KEY, "alice", tombstone).orElseThrow());
        }
    }

    @Test
    void pruningOvertakesSnapshotAndResetAllowsFreshRead() throws Exception {
        try (var keepAlive = h2.getConnection(); var pool = Executors.newSingleThreadExecutor()) {
            new InboxDatabase().inboxFlyway(h2);
            var one = new Replica(h2);
            var two = new Replica(h2);
            one.deliver();
            assertThrows(ResetRequired.class, () -> one.feed.snapshot(KEY, "alice", v -> {
                assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
                CompletableFuture.runAsync(() -> {
                    two.deliver();
                    now = now.plus(Duration.ofDays(1));
                    two.sweep();
                }, pool).join();
            }));
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            var ids = new ArrayList<UUID>();
            var fresh = one.feed.snapshot(KEY, "alice", v -> ids.add(v.message().id()));
            assertEquals(2, ids.size());
            assertEquals(two.feed.current(KEY, "alice"), fresh);
        }
    }

    @Test
    void snapshotStopsAtAccessLossAndSkipsExpiredBufferedViews() throws Exception {
        try (var keepAlive = h2.getConnection()) {
            new InboxDatabase().inboxFlyway(h2);
            var one = new Replica(h2);
            one.deliver();
            one.deliver();
            one.deliver();
            var views = new ArrayList<InboxView>();
            assertThrows(SecurityException.class, () -> one.feed.snapshot(KEY, "alice", views::add, () -> {
                if (!views.isEmpty()) throw new SecurityException();
            }));
            assertEquals(2, views.size());
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            var active = new ArrayList<InboxView>();
            one.feed.snapshot(KEY, "alice", v -> {
                active.add(v);
                now = now.plus(Duration.ofDays(7));
            });
            assertEquals(1, active.size());
        }
    }
}
