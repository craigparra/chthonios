package org.chthonios.inbox.service;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.chthonios.core.model.inbox.InboxPage;
import org.chthonios.core.model.inbox.Notification;
import org.chthonios.inbox.conf.InboxDatabase;
import org.chthonios.inbox.store.InboxKey;
import org.chthonios.inbox.store.InboxRetention;
import org.chthonios.inbox.store.InboxStore;
import org.chthonios.inbox.store.Interactions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import static org.chthonios.inbox.service.InboxService.Action.*;
import static org.chthonios.inbox.store.InboxKey.Kind.NAMED;
import static org.chthonios.inbox.store.InboxKey.Kind.PERSONAL;
import static org.junit.jupiter.api.Assertions.*;

class InboxServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-17T12:00:00.123456Z");
    private static final InboxKey KEY = new InboxKey("one", NAMED, "ops");
    private static final Notification VALUE = new Notification("hello", "title",
            JsonMapper.builder().build().readTree("{\"priority\":2}"));

    private final DataSource h2 = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID());
    private JdbcTemplate jdbc;

    @Test
    void expiryWhileReadingDetailAndRetryingAcknowledgment() throws Exception {
        try (var keepAlive = h2.getConnection()) {
            migrate(h2);
            var writer = new InboxStore(jdbc, Clock.fixed(NOW, ZoneOffset.UTC));
            var id = writer.insert(KEY, VALUE, "verified", NOW.plusSeconds(1)).id();
            try (var context = replica(NOW, Map.of())) {
                context.getBean(InboxService.class).act(KEY, "alice", id, ACKNOWLEDGE);
            }
            assertAll(
                    () -> assertTrue(expireDuringQuery(1, service -> service.get(KEY, "bob", id)).isEmpty()),
                    () -> expireDuringQuery(1, service -> assertThrows(NoSuchElementException.class,
                            () -> service.act(KEY, "bob", id, ACKNOWLEDGE))));
        }
    }

    @Test
    void expiryDuringPageReadPreservesOlderMessages() throws Exception {
        try (var keepAlive = h2.getConnection()) {
            migrate(h2);
            var writer = new InboxStore(jdbc, Clock.fixed(NOW, ZoneOffset.UTC));
            var oldest = writer.insert(KEY, VALUE, "verified", NOW.plusSeconds(10)).id();
            var middle = writer.insert(KEY, VALUE, "verified", NOW.plusSeconds(10)).id();
            writer.insert(KEY, VALUE, "verified", NOW.plusSeconds(1));
            writer.insert(KEY, VALUE, "verified", NOW.plusSeconds(1));
            var first = expireDuringQuery(1, service -> service.list(KEY, "alice", null, 1));
            assertEquals(List.of(middle), ids(first));
            assertEquals(2L, first.nextBefore());
            try (var context = replica(NOW.plusSeconds(1), Map.of())) {
                var last = context.getBean(InboxService.class).list(KEY, "alice", first.nextBefore(), 1);
                assertEquals(List.of(oldest), ids(last));
                assertNull(last.nextBefore());
            }
        }
    }

    @Test
    void expiryDuringFinalReadRollsBackAcknowledgment() throws Exception {
        try (var keepAlive = h2.getConnection()) {
            migrate(h2);
            var writer = new InboxStore(jdbc, Clock.fixed(NOW, ZoneOffset.UTC));
            var id = writer.insert(KEY, VALUE, "verified", NOW.plusSeconds(1)).id();
            var before = writer.withLock(KEY, p -> p);
            expireDuringQuery(2, service -> assertThrows(NoSuchElementException.class,
                    () -> service.act(KEY, "alice", id, ACKNOWLEDGE)));
            assertEquals(before, writer.withLock(KEY, p -> p));
            assertEquals(0, jdbc.queryForObject("select count(*) from inbox_acknowledgment", Integer.class));
            assertEquals(List.of("message.received"), jdbc.queryForList("select event_type from inbox_event", String.class));
        }
    }

    // Hold a real H2 result set open until the application clock reaches the expiry boundary.
    private <T> T expireDuringQuery(int query, Function<InboxService, T> request) throws Exception {
        var reading = new CountDownLatch(1);
        var elapsed = new CountDownLatch(1);
        var clock = new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { throw new UnsupportedOperationException(); }
            @Override public Instant instant() { return elapsed.getCount() == 0 ? NOW.plusSeconds(1) : NOW; }
        };
        var delayed = new JdbcTemplate(h2) {
            private int reads;

            @Override public <R> List<R> query(String sql, RowMapper<R> mapper, Object... args) {
                boolean pause = ++reads == query;
                return super.query(sql, (rs, index) -> {
                    if (pause && index == 0) {
                        reading.countDown();
                        try {
                            assertTrue(elapsed.await(5, TimeUnit.SECONDS));
                        } catch (InterruptedException e) {
                            throw new AssertionError(e);
                        }
                    }
                    return mapper.mapRow(rs, index);
                }, args);
            }
        };
        var store = new InboxStore(jdbc, clock);
        var service = new InboxService(store, new Interactions(delayed, store, clock),
                new InboxRetention.Policy(Duration.ofDays(7), Duration.ofDays(1), List.of()));
        try (var executor = Executors.newSingleThreadExecutor()) {
            var result = executor.submit(() -> request.apply(service));
            try {
                assertTrue(reading.await(5, TimeUnit.SECONDS));
            } finally {
                elapsed.countDown();
            }
            return result.get(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void scheduledSweepUsesConfiguredDefaults() throws Exception {
        try (var keepAlive = h2.getConnection()) {
            migrate(h2);
            try (var writer = replica(NOW, Map.of("chthonios.service.inbox.retention.messages", "2s"))) {
                writer.getBean(InboxService.class).deliver(KEY, VALUE, "verified");
            }
            try (var scheduler = replica(NOW.plusSeconds(2), Map.of(
                    "chthonios.service.inbox.retention.interval", "PT0.05S",
                    "chthonios.service.inbox.retention.replay", "1s"))) {
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (!List.of("message.expired").equals(jdbc.queryForList(
                        "select event_type from inbox_event", String.class))) {
                    if (System.nanoTime() > deadline) fail("Expected scheduled expiry and pruning");
                    TimeUnit.MILLISECONDS.sleep(10);
                }
                assertEquals(0, jdbc.queryForObject("select count(*) from inbox_message", Integer.class));
            }
        }
    }

    @Test
    void replayFloorNeverRecedesAcrossClockSkew() throws Exception {
        try (var keepAlive = h2.getConnection()) {
            migrate(h2);
            try (var ahead = replica(NOW.plusSeconds(5), Map.of()); var behind = replica(NOW, Map.of())) {
                ahead.getBean(InboxService.class).deliver(KEY, VALUE, "verified");
                behind.getBean(InboxService.class).deliver(KEY, VALUE, "verified");
                var store = ahead.getBean(InboxStore.class);
                var retention = ahead.getBean(InboxRetention.class);
                var latest = store.withLock(KEY, p -> p);
                var cutoff = NOW.plus(Duration.ofDays(1));
                retention.sweep(cutoff, 1);
                var gap = store.withLock(KEY, p -> p);
                assertEquals(2, gap.replayFloor());
                assertEquals(latest.highMarker(), gap.floorMarker());
                assertEquals(List.of(1L), jdbc.queryForList("select seq from inbox_event", Long.class));
                retention.sweep(cutoff.plusSeconds(5), 1);
                assertEquals(gap, store.withLock(KEY, p -> p));
                assertEquals(0, jdbc.queryForObject("select count(*) from inbox_event", Integer.class));
                assertEquals(2, ahead.getBean(InboxService.class).list(KEY, "bob", null, 2).messages().size());
            }
        }
    }

    @Test
    void rejectedEventsRollbackInteractionsAndExpiry() throws Exception {
        try (var keepAlive = h2.getConnection()) {
            migrate(h2);
            try (var context = replica(NOW, Map.of())) {
                var store = context.getBean(InboxStore.class);
                var service = context.getBean(InboxService.class);
                var id = service.deliver(KEY, VALUE, "verified").id();
                var seen = service.act(KEY, "alice", id, SEEN);
                var before = store.withLock(KEY, p -> p);
                jdbc.execute("alter table inbox_event add constraint reject_next check (seq < 3)");
                for (var action : List.of(DISMISS, ACKNOWLEDGE)) {
                    assertThrows(DataIntegrityViolationException.class, () -> service.act(KEY, "alice", id, action));
                }
                var retention = context.getBean(InboxRetention.class);
                assertThrows(DataIntegrityViolationException.class, () -> retention.sweep(seen.message().expires(), 1));
                assertEquals(before, store.withLock(KEY, p -> p));
                assertEquals(seen, service.get(KEY, "alice", id).orElseThrow());
            }
        }
    }

    private void migrate(DataSource dataSource) throws Exception {
        var db = new InboxDatabase();
        db.inboxFlyway(dataSource);
        jdbc = db.inboxJdbcTemplate(dataSource);
    }

    private AnnotationConfigApplicationContext replica(Instant now, Map<String, Object> settings) {
        var context = new AnnotationConfigApplicationContext();
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("fixture", settings));
        context.registerBean("inboxJdbcTemplate", JdbcTemplate.class, () -> jdbc);
        context.registerBean("inboxClock", Clock.class, () -> Clock.fixed(now, ZoneOffset.UTC));
        context.register(InboxStore.class, InboxRetention.class, Interactions.class, InboxService.class);
        context.refresh();
        return context;
    }

    private static List<UUID> ids(InboxPage page) {
        return page.messages().stream().map(view -> view.message().id()).toList();
    }

    @Test
    void privateDismissalAndSharedAck() throws Exception {
        try (var keepAlive = h2.getConnection()) {
            migrate(h2);
            verifyInteractions();
        }
    }

    @Test
    void postgresInteractionsAndCleanup(@TempDir Path temp) throws Exception {
        try (var db = EmbeddedPostgres.builder().setOverrideWorkingDirectory(temp.resolve("bin").toFile())
                .setDataDirectory(temp.resolve("data")).setServerConfig("listen_addresses", "127.0.0.1")
                .setServerConfig("unix_socket_directories", "").start()) {
            migrate(db.getPostgresDatabase());
            verifyInteractions();
            verifyCleanup();
        }
    }

    private void verifyInteractions() throws Exception {
        try (var one = replica(NOW, Map.of()); var two = replica(NOW.plusSeconds(1), Map.of());
             var pool = Executors.newFixedThreadPool(2)) {
            var service = one.getBean(InboxService.class);
            var other = two.getBean(InboxService.class);
            var id = service.deliver(KEY, VALUE, "verified").id();
            var detail = service.get(KEY, "alice", id).orElseThrow();
            assertEquals(VALUE, detail.message().notification());
            assertEquals("verified", detail.message().source());
            assertEquals(NOW.plus(Duration.ofDays(7)), detail.message().expires());
            assertNull(detail.seenAt());
            assertNull(detail.acknowledgment());
            service.act(KEY, "alice", id, DISMISS);
            assertEquals(NOW, other.act(KEY, "alice", id, DISMISS).dismissedAt());
            assertEquals(NOW, other.get(KEY, "alice", id).orElseThrow().dismissedAt());
            var aliceList = ids(other.list(KEY, "alice", null, 10));
            var bobList = ids(service.list(KEY, "bob", null, 10));
            assertFalse(aliceList.contains(id));
            assertTrue(bobList.contains(id));
            assertNull(service.get(KEY, "bob", id).orElseThrow().dismissedAt());
            var barrier = new CyclicBarrier(2);
            var alice = pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return service.act(KEY, "alice", id, ACKNOWLEDGE);
            });
            var bob = pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return other.act(KEY, "bob", id, ACKNOWLEDGE);
            });
            var winner = alice.get(10, TimeUnit.SECONDS).acknowledgment();
            assertEquals(winner, bob.get(10, TimeUnit.SECONDS).acknowledgment());
            assertEquals(Map.of("alice", NOW, "bob", NOW.plusSeconds(1)).get(winner.actor()), winner.at());
            var repeatedAck = other.act(KEY, "bob", id, ACKNOWLEDGE).acknowledgment();
            assertEquals(winner, repeatedAck);
            assertEquals(winner, service.get(KEY, "alice", id).orElseThrow().acknowledgment());
            assertEquals(List.of(id), ids(other.list(KEY, "bob", null, 10)));
            assertTrue(ids(service.list(KEY, "alice", null, 10)).isEmpty());
            int acknowledgmentEvents = jdbc.queryForObject("""
                    select count(*) from inbox_event where event_type='message.acknowledged'
                    and viewer is null and actor=?
                    """, Integer.class, winner.actor());
            assertEquals(1, acknowledgmentEvents);
            assertNull(other.act(KEY, "alice", id, RESTORE).dismissedAt());
            service.act(KEY, "alice", id, RESTORE);
            assertEquals(List.of(id), ids(service.list(KEY, "alice", null, 10)));
            int implicitSeenEvents = jdbc.queryForObject(
                    "select count(*) from inbox_event where event_type='message.seen'", Integer.class);
            assertEquals(0, implicitSeenEvents);
            service.act(KEY, "alice", id, SEEN);
            assertEquals(NOW, other.act(KEY, "alice", id, SEEN).seenAt());
            assertNull(other.get(KEY, "bob", id).orElseThrow().seenAt());
            assertEquals(List.of("message.dismissed", "message.restored", "message.seen"), jdbc.queryForList(
                    "select event_type from inbox_event where viewer='alice' and actor is null order by seq", String.class));
            assertEquals(5, jdbc.queryForObject("select count(*) from inbox_event", Integer.class));
            other.act(KEY, "alice", id, DISMISS);
            assertEquals(NOW, other.act(KEY, "alice", id, RESTORE).seenAt());
        }
    }

    @Test
    void pagingAndDetailStayWithinInbox() throws Exception {
        try (var keepAlive = h2.getConnection()) {
            migrate(h2);
            try (var context = replica(NOW, Map.of())) {
                var service = context.getBean(InboxService.class);
                var oldest = service.deliver(KEY, VALUE, "verified").id();
                var hidden = service.deliver(KEY, VALUE, "verified").id();
                service.act(KEY, "alice", hidden, DISMISS);
                var newest = service.deliver(KEY, VALUE, "verified").id();
                var first = service.list(KEY, "alice", null, 1);
                assertEquals(List.of(newest), ids(first));
                assertEquals(4L, first.nextBefore());
                service.deliver(KEY, VALUE, "verified");
                var last = service.list(KEY, "alice", first.nextBefore(), 1);
                assertEquals(List.of(oldest), ids(last));
                assertNull(last.nextBefore());
                for (var key : List.of(new InboxKey("two", NAMED, "ops"), new InboxKey("one", PERSONAL, "ops"),
                        new InboxKey("one", NAMED, "other"))) {
                    assertTrue(service.get(key, "alice", newest).isEmpty());
                    assertTrue(service.list(key, "alice", null, 10).messages().isEmpty());
                    assertThrows(NoSuchElementException.class, () -> service.act(key, "alice", newest, SEEN));
                }
                assertThrows(IllegalArgumentException.class, () -> service.list(KEY, "alice", null, 0));
                assertThrows(IllegalArgumentException.class, () -> service.list(KEY, "alice", null, Integer.MAX_VALUE));
                assertThrows(IllegalArgumentException.class, () -> service.act(KEY, "alice", newest, READ));
                assertThrows(IllegalArgumentException.class, () -> service.act(KEY, "alice", newest, DELIVER));
                assertThrows(IllegalArgumentException.class, () -> service.act(KEY, "", newest, SEEN));
            }
        }
    }

    @Test
    void expiryAndCompetingSweeps() throws Exception {
        try (var keepAlive = h2.getConnection()) {
            migrate(h2);
            verifyCleanup();
        }
    }

    private void verifyCleanup() throws Exception {
        var settings = Map.<String, Object>of(
                "chthonios.service.inbox.retention.named[0].realm", "one",
                "chthonios.service.inbox.retention.named[0].name", "ops",
                "chthonios.service.inbox.retention.named[0].messages", "10s",
                "chthonios.service.inbox.retention.named[0].replay", "20s");
        var expires = NOW.plusSeconds(10);
        try (var start = replica(NOW, settings); var one = replica(expires, settings);
             var two = replica(expires, settings); var pool = Executors.newFixedThreadPool(4)) {
            var service = start.getBean(InboxService.class);
            var id = service.deliver(KEY, VALUE, "verified").id();
            service.act(KEY, "alice", id, SEEN);
            service.act(KEY, "bob", id, ACKNOWLEDGE);
            var raced = service.deliver(KEY, VALUE, "verified").id();
            var personal = new InboxKey("one", PERSONAL, "ops");
            var keep = service.deliver(personal, VALUE, "verified").id();
            var expired = one.getBean(InboxService.class);
            var afterExpiry = expired.get(KEY, "alice", id);
            assertTrue(afterExpiry.isEmpty());
            assertFalse(ids(expired.list(KEY, "alice", null, 10)).contains(id));
            assertThrows(NoSuchElementException.class, () -> expired.act(KEY, "alice", id, SEEN));
            var barrier = new CyclicBarrier(4);
            var results = List.of(one, two).stream().map(replica -> pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return replica.getBean(InboxRetention.class).sweep(expires, 1);
            })).toList();
            var acknowledgments = Set.of("alice", "bob").stream().map(viewer -> pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return assertThrows(NoSuchElementException.class, () -> expired.act(KEY, viewer, raced, ACKNOWLEDGE));
            })).toList();
            for (var ack : acknowledgments) ack.get(10, TimeUnit.SECONDS);
            int swept = 0;
            for (var result : results) {
                int count = result.get(10, TimeUnit.SECONDS);
                assertTrue(count <= 1);
                swept += count;
            }
            var retention = one.getBean(InboxRetention.class);
            assertEquals(2, swept + retention.sweep(expires, 2));
            assertEquals(0, retention.sweep(expires, 2));
            assertTrue(expired.get(personal, "alice", keep).isPresent());
            for (var table : List.of("inbox_message", "inbox_interaction", "inbox_acknowledgment")) {
                assertEquals(0, jdbc.queryForObject("select count(*) from " + table +
                        " where message_id in (?,?)", Integer.class, id, raced));
            }
            assertEquals(0, jdbc.queryForObject("""
                    select count(*) from inbox_event where message_id=? and event_type='message.acknowledged'
                    """, Integer.class, raced));
            assertEquals(2, jdbc.queryForObject(
                    "select count(*) from inbox_event where event_type='message.expired'", Integer.class));
            assertEquals(Set.of(id, raced), Set.copyOf(jdbc.queryForList("""
                    select message_id from inbox_event where event_type='message.expired'
                    and viewer is null and actor is null
                    """, UUID.class)));
            var store = one.getBean(InboxStore.class);
            var boundary = store.withLock(KEY, p -> p);
            assertEquals(0, boundary.replayFloor());
            var last = jdbc.queryForObject("""
                    select marker from inbox_event where message_id=? and event_type='message.received'
                    """, UUID.class, raced);
            retention.sweep(NOW.plusSeconds(21), 20);
            var pruned = store.withLock(KEY, p -> p);
            assertEquals(boundary.highWater() - 2, pruned.replayFloor());
            assertEquals(last, pruned.floorMarker());
            assertEquals(boundary.highMarker(), pruned.highMarker());
            assertEquals(2, jdbc.queryForObject("select count(*) from inbox_event where kind='NAMED'", Integer.class));
            assertEquals(0, store.withLock(personal, p -> p).replayFloor());
            retention.sweep(NOW.plus(Duration.ofDays(1)), 20);
            assertEquals(0, jdbc.queryForObject("select count(*) from inbox_event", Integer.class));
            assertEquals(boundary.highMarker(), store.withLock(KEY, p -> p).floorMarker());
        }
    }

    @Test
    void notificationBudgetCountsEscapingSubjectAndStructuredData() {
        assertDoesNotThrow(() -> new Notification("é".repeat(32761), null, null));
        assertThrows(IllegalArgumentException.class, () -> new Notification("é".repeat(32761) + "x", null, null));
        assertThrows(IllegalArgumentException.class, () -> new Notification("x", "\"".repeat(32768), null));
        var json = JsonMapper.shared();
        var data = json.createObjectNode().put("large", "a".repeat(65530));
        assertThrows(IllegalArgumentException.class, () -> new Notification("x", null, data));
        var mutable = new ArrayList<>(List.of("original"));
        var value = new Notification("x", null, json.createObjectNode().putPOJO("labels", mutable));
        mutable.add("a".repeat(65536));
        assertEquals(json.readTree("{\"labels\":[\"original\"]}"), value.data());
    }

    @Test
    void byteLimitedPagesResumeAfterLastVisibleRow() throws Exception {
        try (var keepAlive = h2.getConnection()) {
            migrate(h2);
            try (var context = replica(NOW, Map.of())) {
                var service = context.getBean(InboxService.class);
                var note = new Notification("é".repeat(32761), null, null);
                var expected = new ArrayList<UUID>();
                for (int index = 0; index < 65; index++) {
                    expected.addFirst(service.deliver(KEY, note, "verified").id());
                }
                var first = service.list(KEY, "alice", null, 500);
                // 64 exact-size notifications alone fill 4 MiB. The views and envelope also count.
                assertEquals(expected.subList(0, 63), ids(first));
                assertTrue(JsonMapper.shared().writeValueAsBytes(first).length <= 4 * 1024 * 1024);
                assertEquals(3L, first.nextBefore());
                var rest = service.list(KEY, "alice", first.nextBefore(), 500);
                assertEquals(expected.subList(63, 65), ids(rest));
                assertNull(rest.nextBefore());
            }
        }
    }

    @Test
    void expiryDuringLaterBatchDropsEarlierRowsAndRefills() throws Exception {
        try (var keepAlive = h2.getConnection()) {
            migrate(h2);
            var writer = new InboxStore(jdbc, Clock.fixed(NOW, ZoneOffset.UTC));
            var survivors = new ArrayList<UUID>();
            for (int index = 0; index < 70; index++) {
                survivors.addFirst(writer.insert(KEY, VALUE, "verified", NOW.plusSeconds(10)).id());
            }
            writer.insert(KEY, VALUE, "verified", NOW.plusSeconds(1));
            var first = expireDuringQuery(2, service -> service.list(KEY, "alice", null, 69));
            assertEquals(survivors.subList(0, 69), ids(first));
            assertEquals(2L, first.nextBefore());
        }
    }
}
