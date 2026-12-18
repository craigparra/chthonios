package org.chthonios.user.directory;

import org.chthonios.user.conf.DirectoryCatalog;
import org.chthonios.user.spi.DirectoryScan;
import org.chthonios.user.spi.SourceUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Holds each realm's last good snapshot on this replica and shares it through the {@link SnapshotCache}.
 *
 * <p>A refresh scans every source of the realm, merges the scans and only then writes, so a failure leaves the last
 * good snapshot in place. One refresh runs at a time per realm on each replica; a refresh that waited while another
 * published returns without scanning. A fresh snapshot another replica shared is adopted instead of scanning.</p>
 */
@Component
@EnableScheduling
public class SnapshotStore {
    private static final Logger LOG = LoggerFactory.getLogger(SnapshotStore.class);
    static final String TTL = "${chthonios.service.user.cache.ttl:PT15M}";

    private final DirectoryCatalog catalog;
    private final DirectoryMerger merger;
    private final SnapshotCache cache;
    private final Clock clock;
    private final Duration ttl;
    private final Map<String, Realm> realms = new ConcurrentHashMap<>();

    private static final class Realm {
        final ReentrantLock lock = new ReentrantLock();
        volatile DirectorySnapshot snapshot;
        /** Counts snapshots published on this replica. */
        volatile long generation;
        volatile boolean attempted;
    }

    @Autowired
    public SnapshotStore(DirectoryCatalog catalog, DirectoryMerger merger, SnapshotCache cache,
                         @Value(TTL) String ttl) {
        this(catalog, merger, cache, Clock.systemUTC(), Duration.parse(ttl));
    }

    public SnapshotStore(DirectoryCatalog catalog, DirectoryMerger merger, SnapshotCache cache, Clock clock,
                         Duration ttl) {
        if (ttl == null || !ttl.isPositive()) throw new IllegalArgumentException("Invalid directory snapshot TTL");
        this.catalog = catalog;
        this.merger = merger;
        this.cache = cache;
        this.clock = clock;
        this.ttl = ttl;
    }

    /**
     * The realm's last good snapshot. The first read on this replica refreshes; later reads never wait for a source.
     *
     * @throws IllegalArgumentException if the realm is not configured
     */
    public Optional<DirectorySnapshot> current(String realm) {
        var state = realm(realm);
        if (state.snapshot == null && !state.attempted) refresh(realm, true);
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

    @Scheduled(initialDelayString = TTL, fixedDelayString = TTL)
    void refreshAll() {
        for (var realm : catalog.realms()) refresh(realm);
    }

    /** True when there is no snapshot or it is older than the TTL. */
    boolean stale(DirectorySnapshot snapshot) {
        return snapshot == null || snapshot.takenAt().plus(ttl).isBefore(clock.instant());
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
            if (lazy && state.attempted) return state.snapshot != null;
            state.attempted = true;
            if (state.generation != seen) return true;
            var shared = cache.get(realm).orElse(null);
            if (shared != null && !stale(shared)
                    && (state.snapshot == null || shared.takenAt().isAfter(state.snapshot.takenAt()))) {
                publish(state, shared);
                return true;
            }
            var scans = new ArrayList<DirectoryScan>(sources.size());
            for (var source : sources) scans.add(source.scan(realm));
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
