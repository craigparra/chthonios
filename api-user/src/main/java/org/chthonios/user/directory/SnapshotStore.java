package org.chthonios.user.directory;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.chthonios.user.conf.DirectoryCatalog;
import org.chthonios.user.spi.DirectoryScan;
import org.chthonios.user.spi.SourceUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Holds each realm's last good snapshot on this replica and shares it through the {@link SnapshotCache}.
 *
 * <p>A refresh scans every source of the realm, merges the scans and only then writes, so a failure leaves the last
 * good snapshot in place. One refresh runs at a time per realm on each replica; a refresh that waited while another
 * published returns without scanning. A shared snapshot from another replica is adopted instead of scanning while
 * it is not yet due. A snapshot is due a tenth of the TTL before it turns stale, so stale means refreshes have been
 * failing and the last good snapshot is being served.</p>
 *
 * <p>Due refreshes run on a thread of their own, not Spring's shared scheduler, so a slow scan delays no other
 * scheduled work.</p>
 */
@Component
public class SnapshotStore {
    private static final Logger LOG = LoggerFactory.getLogger(SnapshotStore.class);
    static final String TTL = "${chthonios.service.user.cache.ttl:PT15M}";
    static final String RETRY = "${chthonios.service.user.directory-retry:PT30S}";
    static final Duration DEFAULT_RETRY = Duration.ofSeconds(30);
    static final String REFRESH_THREAD = "user-directory-refresh";

    private final DirectoryCatalog catalog;
    private final DirectoryMerger merger;
    private final SnapshotCache cache;
    private final Clock clock;
    private final Duration ttl;
    private final Duration retry;
    private final Map<String, Realm> realms = new ConcurrentHashMap<>();
    private ScheduledExecutorService scheduler;

    private static final class Realm {
        final ReentrantLock lock = new ReentrantLock();
        volatile DirectorySnapshot snapshot;
        /** Counts snapshots published on this replica. */
        volatile long generation;
        /** When this replica last tried to refresh, or null. */
        volatile Instant attempted;
    }

    /** Creates the store from the configured lifetime and retry interval. */
    @Autowired
    public SnapshotStore(DirectoryCatalog catalog, DirectoryMerger merger, SnapshotCache cache,
                         @Value(TTL) String ttl, @Value(RETRY) String retry) {
        this(catalog, merger, cache, Clock.systemUTC(), Duration.parse(ttl), Duration.parse(retry));
    }

    /** Creates the store with the default retry interval. */
    public SnapshotStore(DirectoryCatalog catalog, DirectoryMerger merger, SnapshotCache cache, Clock clock,
                         Duration ttl) {
        this(catalog, merger, cache, clock, ttl, DEFAULT_RETRY);
    }

    /** Creates the store. The lifetime and retry interval must be positive. */
    public SnapshotStore(DirectoryCatalog catalog, DirectoryMerger merger, SnapshotCache cache, Clock clock,
                         Duration ttl, Duration retry) {
        if (ttl == null || !ttl.isPositive()) throw new IllegalArgumentException("Invalid directory snapshot TTL");
        if (retry == null || !retry.isPositive()) throw new IllegalArgumentException("Invalid directory retry");
        this.catalog = catalog;
        this.merger = merger;
        this.cache = cache;
        this.clock = clock;
        this.ttl = ttl;
        this.retry = retry;
    }

    /**
     * The realm's last good snapshot. While the realm has none, a read refreshes, at most once per retry interval;
     * once it has one, reads never wait for a source.
     *
     * @throws IllegalArgumentException if the realm is not configured
     */
    public Optional<DirectorySnapshot> current(String realm) {
        var state = realm(realm);
        if (state.snapshot == null && due(state)) refresh(realm, true);
        return Optional.ofNullable(state.snapshot);
    }

    /**
     * Brings the realm's snapshot up to date. Returns false, keeping the last good snapshot, when any source fails.
     *
     * @throws IllegalArgumentException if the realm is not configured
     */
    public boolean refresh(String realm) {
        return refresh(realm, false);
    }

    /** Starts checking for due refreshes every retry interval, on the store's own thread. */
    @PostConstruct
    public synchronized void start() {
        if (scheduler != null) return;
        scheduler = Executors.newSingleThreadScheduledExecutor(task -> {
            var thread = new Thread(task, REFRESH_THREAD);
            thread.setDaemon(true);
            return thread;
        });
        long delay = retry.toNanos();
        scheduler.scheduleWithFixedDelay(() -> {
            try {
                refreshDue();
            } catch (RuntimeException failure) {
                // A failed round must not end the schedule.
                LOG.warn("Directory refresh round failed");
            }
        }, delay, delay, TimeUnit.NANOSECONDS);
    }

    /** Stops the scheduled refreshes, interrupting a scan in progress. */
    @PreDestroy
    public synchronized void stop() {
        if (scheduler == null) return;
        scheduler.shutdownNow();
        try {
            scheduler.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        scheduler = null;
    }

    /**
     * Runs every retry interval. Refreshes a realm whose snapshot is due, a tenth of the TTL before it would turn
     * stale, so a healthy replica never reports stale while it scans; and retries a realm with no snapshot yet.
     */
    void refreshDue() {
        for (var realm : catalog.realms()) {
            var state = realm(realm);
            var snapshot = state.snapshot;
            if (snapshot == null ? due(state) : due(snapshot)) refresh(realm);
        }
    }

    /** True once the snapshot is within a tenth of the TTL of turning stale. */
    private boolean due(DirectorySnapshot snapshot) {
        return !clock.instant().isBefore(snapshot.takenAt().plus(ttl).minus(ttl.dividedBy(10)));
    }

    /** True when there is no snapshot or it is older than the TTL. */
    boolean stale(DirectorySnapshot snapshot) {
        return snapshot == null || snapshot.takenAt().plus(ttl).isBefore(clock.instant());
    }

    private boolean due(Realm state) {
        var last = state.attempted;
        return last == null || !clock.instant().isBefore(last.plus(retry));
    }

    private Realm realm(String realm) {
        catalog.sources(realm);
        return realms.computeIfAbsent(realm, r -> new Realm());
    }

    private boolean refresh(String realm, boolean lazy) {
        var sources = catalog.sources(realm);
        var state = realm(realm);
        long seen = state.generation;
        state.lock.lock();
        try {
            // Another read may have refreshed, or tried to, while this one waited.
            if (lazy && (state.snapshot != null || !due(state))) return state.snapshot != null;
            state.attempted = clock.instant();
            if (state.generation != seen) return true;
            // A snapshot cached before sources were recorded counts as absent: its anchors cannot be qualified.
            var shared = cache.get(realm).filter(cached -> cached.sources() != null).orElse(null);
            // Adopt only a snapshot that is not yet due, so that adopting never postpones a needed scan.
            if (shared != null && !due(shared)
                    && (state.snapshot == null || shared.takenAt().isAfter(state.snapshot.takenAt()))) {
                publish(state, shared);
                return true;
            }
            var scans = new LinkedHashMap<String, DirectoryScan>();
            for (var source : sources) scans.put(source.name(), source.scan(realm));
            var snapshot = merger.merge(scans);
            cache.put(realm, snapshot, ttl);
            publish(state, snapshot);
            return true;
        } catch (SourceUnavailableException | RuntimeException failure) {
            LOG.warn("Directory refresh failed for realm {}; keeping the last snapshot", realm);
            return false;
        } finally {
            state.lock.unlock();
        }
    }

    private static void publish(Realm state, DirectorySnapshot snapshot) {
        state.snapshot = snapshot;
        state.generation++;
    }
}
