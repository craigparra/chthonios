package org.chthonios.user.directory;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.chthonios.user.conf.DirectoryCatalog;
import org.chthonios.user.conf.UserSettings;
import org.chthonios.user.spi.*;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class SnapshotStoreTest {

    private static final Duration TTL = Duration.ofMinutes(15);

    private static final class MutableClock extends Clock {
        private volatile Instant now = Instant.parse("2026-12-18T00:00:00Z");
        void advance(Duration duration) { now = now.plus(duration); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    private static final class FakeCache implements SnapshotCache {
        private final Map<String, DirectorySnapshot> entries = new ConcurrentHashMap<>();
        private final Map<String, AtomicInteger> puts = new ConcurrentHashMap<>();
        public Optional<DirectorySnapshot> get(String realm) { return Optional.ofNullable(entries.get(realm)); }
        public void put(String realm, DirectorySnapshot snapshot, Duration ttl) {
            assertEquals(TTL, ttl);
            puts.computeIfAbsent(realm, r -> new AtomicInteger()).incrementAndGet();
            entries.put(realm, snapshot);
        }
        int puts(String realm) { return puts.getOrDefault(realm, new AtomicInteger()).get(); }
    }

    /** A source that can fail, or hold its next scan until released. */
    private static final class ScriptedSource implements DirectorySource {
        private final String name;
        final AtomicInteger scans = new AtomicInteger();
        final AtomicBoolean fail = new AtomicBoolean();
        volatile CountDownLatch entered;
        volatile CountDownLatch release;
        volatile String thread;

        ScriptedSource(String name) { this.name = name; }
        public String name() { return name; }

        public DirectoryScan scan(String realm) throws SourceUnavailableException {
            thread = Thread.currentThread().getName();
            scans.incrementAndGet();
            if (entered != null) {
                entered.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("not released");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new SourceUnavailableException("interrupted");
                }
            }
            if (fail.get()) throw new SourceUnavailableException("Directory source unavailable");
            return new DirectoryScan(List.of(new SourcePrincipal(name + "-user", "anchor", PrincipalKind.PERSON,
                    "User", null, null, "Engineering", null, null, null, null, null, null)), List.of());
        }
    }

    private static DirectoryCatalog catalog(ScriptedSource... sources) {
        var instances = new java.util.HashMap<String, Map<String, Object>>();
        for (var source : sources) instances.put(source.name(), Map.of("type", "scripted"));
        var names = java.util.Arrays.stream(sources).map(ScriptedSource::name).toList();
        var settings = new UserSettings(Map.of("default", new UserSettings.Realm(names)), instances);
        var byName = java.util.Arrays.stream(sources)
                .collect(java.util.stream.Collectors.toMap(ScriptedSource::name, s -> s));
        DirectorySourceFactory factory = new DirectorySourceFactory() {
            public String type() { return "scripted"; }
            public DirectorySource create(SourceConfiguration config) { return byName.get(config.name()); }
        };
        return new DirectoryCatalog(settings, List.of(factory));
    }

    private static SnapshotStore store(DirectoryCatalog catalog, SnapshotCache cache, Clock clock) {
        return new SnapshotStore(catalog, new DirectoryMerger(new SimpleMeterRegistry(), clock), cache, clock, TTL);
    }

    private static void awaitParked(Thread thread) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (thread.getState() != Thread.State.WAITING) {
            if (System.nanoTime() > deadline) fail("second refresh never waited for the first");
            Thread.sleep(5);
        }
    }

    @Test
    void refreshKeepsLastGood() throws Exception {
        var clock = new MutableClock();
        var corp = new ScriptedSource("corp");
        var guests = new ScriptedSource("guests");
        var catalog = catalog(corp, guests);
        var cache = new FakeCache();
        var store = store(catalog, cache, clock);
        var service = new DirectoryService(store);

        // Two refreshes race on one replica: the second waits for the first and publishes nothing itself.
        corp.entered = new CountDownLatch(1);
        corp.release = new CountDownLatch(1);
        int putsBefore = cache.puts("default");
        var results = new boolean[2];
        var racer = new Thread(() -> results[0] = store.refresh("default"));
        racer.start();
        assertTrue(corp.entered.await(5, TimeUnit.SECONDS));
        corp.entered = null;
        var waiter = new Thread(() -> results[1] = store.refresh("default"));
        waiter.start();
        awaitParked(waiter);
        corp.release.countDown();
        racer.join(5000);
        waiter.join(5000);
        assertTrue(results[0] && results[1]);
        assertEquals(1, corp.scans.get());
        assertEquals(1, cache.puts("default") - putsBefore);
        var first = store.current("default").orElseThrow();
        assertEquals(Set.of("corp-user", "guests-user"), first.principals().keySet());
        assertFalse(service.facets("default").stale());

        // Another replica adopts the fresh shared snapshot instead of scanning.
        var replica = store(catalog, cache, clock);
        assertSame(first, replica.current("default").orElseThrow());
        assertEquals(1, corp.scans.get());

        // The TTL passes and one of the realm's sources fails: the earlier one's scan is not published.
        clock.advance(TTL.plusSeconds(1));
        guests.fail.set(true);
        assertFalse(store.refresh("default"));
        assertEquals(2, corp.scans.get());
        assertSame(first, store.current("default").orElseThrow());
        assertTrue(service.facets("default").stale());
        assertEquals(first.takenAt(), service.facets("default").snapshotAt());
        assertEquals(1, cache.puts("default"));

        // Recovery publishes a new snapshot.
        guests.fail.set(false);
        assertTrue(store.refresh("default"));
        assertNotSame(first, store.current("default").orElseThrow());
        assertFalse(service.stale("default"));
        assertEquals(2, cache.puts("default"));
    }

    @Test
    void adoptedSnapshotIsRefreshedBeforeItTurnsStale() throws Exception {
        var clock = new MutableClock();
        var corp = new ScriptedSource("corp");
        var catalog = catalog(corp);
        var cache = new FakeCache();
        var shared = store(catalog, cache, clock).current("default").orElseThrow();

        // Another replica starts 13 minutes later and adopts the shared snapshot.
        clock.advance(Duration.ofMinutes(13));
        var replica = store(catalog, cache, clock);
        var service = new DirectoryService(replica);
        assertSame(shared, replica.current("default").orElseThrow());
        assertEquals(1, corp.scans.get());

        // Ticks before the refresh point leave it alone. The tick that rescans does so early enough that the
        // snapshot being served does not turn stale while the scan takes a minute.
        replica.refreshDue();
        assertEquals(1, corp.scans.get());
        for (int tick = 0; tick < 6 && corp.scans.get() < 2; tick++) {
            clock.advance(Duration.ofSeconds(30));
            corp.entered = new CountDownLatch(1);
            corp.release = new CountDownLatch(1);
            var ticker = new Thread(replica::refreshDue);
            ticker.start();
            while (ticker.isAlive() && corp.entered.getCount() > 0) Thread.sleep(1);
            if (corp.entered.getCount() == 0) {
                clock.advance(Duration.ofMinutes(1));
                assertFalse(service.stale("default"));
            }
            corp.release.countDown();
            ticker.join(5000);
            corp.entered = null;
            assertFalse(service.stale("default"));
        }
        assertEquals(2, corp.scans.get());
        assertFalse(service.facets("default").stale());
        assertNotSame(shared, replica.current("default").orElseThrow());

        // A replica only adopts a shared snapshot that is not yet due.
        clock.advance(Duration.ofMinutes(14));
        store(catalog, cache, clock).current("default");
        assertEquals(3, corp.scans.get());
    }

    @Test
    void scheduledRefreshRunsOnItsOwnThread() throws Exception {
        var corp = new ScriptedSource("corp");
        var clock = new MutableClock();
        var store = new SnapshotStore(catalog(corp), new DirectoryMerger(new SimpleMeterRegistry(), clock),
                new FakeCache(), clock, TTL, Duration.ofMillis(20));
        store.start();
        try {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (corp.scans.get() == 0 && System.nanoTime() < deadline) Thread.sleep(10);
            assertEquals(1, corp.scans.get());
            // Not Spring's shared scheduler, so a slow scan delays no other scheduled work.
            assertEquals(SnapshotStore.REFRESH_THREAD, corp.thread);
        } finally {
            store.stop();
        }
        // Once stopped, a due realm is no longer refreshed.
        corp.fail.set(true);
        clock.advance(TTL);
        Thread.sleep(100);
        assertEquals(1, corp.scans.get());
    }

    @Test
    void retriesBeforeFirstSnapshot() {
        var clock = new MutableClock();
        var corp = new ScriptedSource("corp");
        corp.fail.set(true);
        var store = store(catalog(corp), new FakeCache(), clock);

        assertTrue(store.current("default").isEmpty());
        assertEquals(1, corp.scans.get());
        clock.advance(Duration.ofSeconds(29));
        corp.fail.set(false);
        assertTrue(store.current("default").isEmpty());
        assertEquals(1, corp.scans.get());
        clock.advance(Duration.ofSeconds(1));
        assertEquals(Set.of("corp-user"), store.current("default").orElseThrow().principals().keySet());
        assertEquals(2, corp.scans.get());
        // Once there is a snapshot, reads never call a source.
        clock.advance(Duration.ofMinutes(1));
        store.current("default");
        assertEquals(2, corp.scans.get());
    }

    @Test
    void firstReadRefreshesLazilyAndSerialises() throws Exception {
        var clock = new MutableClock();
        var corp = new ScriptedSource("corp");
        var cache = new FakeCache();
        var store = store(catalog(corp), cache, clock);
        var service = new DirectoryService(store);

        assertEquals(1, service.search("default", "", Map.of(), 0, 25).total());
        assertEquals(1, corp.scans.get());
        assertEquals(1, cache.puts("default"));
        assertThrows(IllegalArgumentException.class, () -> store.current("nowhere"));

        var snapshot = store.current("default").orElseThrow();
        var mapper = JsonMapper.builder().build();
        assertEquals(snapshot, mapper.readValue(mapper.writeValueAsString(snapshot), DirectorySnapshot.class));

        // A realm whose only source is down at first read has no snapshot, and reports it as stale.
        var down = new ScriptedSource("down");
        down.fail.set(true);
        var empty = new DirectoryService(store(catalog(down), new FakeCache(), clock));
        var page = empty.search("default", "", Map.of(), 0, 25);
        assertEquals(0, page.total());
        assertTrue(page.stale());
        assertNull(page.snapshotAt());
        assertTrue(empty.card("default", "down-user").isEmpty());
    }

    @Test
    void unsourcedCachedSnapshotIsRescanned() {
        var clock = new MutableClock();
        var corp = new ScriptedSource("corp");
        var cache = new FakeCache();
        // A fresh snapshot shared in the earlier format, which did not record the source of each principal.
        var mapper = JsonMapper.builder().build();
        var earlier = mapper.readValue("""
                {"principals":{"corp-user":{"subject":"corp-user","anchor":"anchor","kind":"PERSON"}},
                 "groups":{},"takenAt":"2026-12-18T00:00:00Z"}
                """, DirectorySnapshot.class);
        assertNull(earlier.sources());
        assertNull(earlier.sourceOf("corp-user"));
        cache.entries.put("default", earlier);

        var store = store(catalog(corp), cache, clock);
        var snapshot = store.current("default").orElseThrow();
        assertEquals(1, corp.scans.get());
        assertNotSame(earlier, snapshot);
        assertEquals("corp", snapshot.sourceOf("Corp-User"));
        // The rescan replaced the shared copy, so the next replica adopts it.
        assertSame(snapshot, store(catalog(corp), cache, clock).current("default").orElseThrow());
        assertEquals(1, corp.scans.get());
    }
}
