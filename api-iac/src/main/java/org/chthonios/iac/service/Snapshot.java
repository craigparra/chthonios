package org.chthonios.iac.service;

import java.util.function.Predicate;
import org.chthonios.iac.service.scope.IndexTrust;
import org.chthonios.iac.service.scope.OperationValues;
import org.chthonios.iac.service.scope.TypeRevision;

/**
 * A value loaded on first use and replaced whole, so readers see all of one load or all of another.
 *
 * <p>{@link #clear()} discards any load already in progress: its rows may predate the change that caused the
 * clear. Loads run outside the lock, because loading one kind can read another.</p>
 *
 * @param <T> the value type, which must not change after loading unless it's safe for concurrent use
 */
final class Snapshot<T> {

    /** Loads the value that a snapshot holds. */
    @FunctionalInterface
    interface Loader<T> {
        /** Loads the current value. */
        T load() throws Exception;
    }

    /** Reads the revision of a list in the current transaction. */
    @FunctionalInterface
    interface Revisions {
        /** Returns the revision, or {@code null} if there is none and operations can't share the list. */
        Long read(TypeRevision list) throws Exception;
    }

    /** A value that an operation loaded from committed rows, and the revision it saw. */
    private record Committed<T>(long revision, T value) {}

    /** Loads to attempt while changes keep arriving, before returning one without keeping it. */
    private static final int MAX_LOADS = 3;

    private final Loader<T> loader;
    private final Predicate<T> keep;
    private final TypeRevision list;
    private final Revisions revisions;
    private volatile T value;
    private long version;
    private Committed<T> committed;
    private long releases;

    /**
     * @param loader loads the value
     * @param keep   whether to keep a loaded value, or load again on the next read
     */
    Snapshot(Loader<T> loader, Predicate<T> keep) {
        this(loader, keep, null, null);
    }

    /**
     * @param loader   loads the value
     * @param keep     whether to keep a loaded value, or load again on the next read
     * @param list      the list that this value holds. A scope operation then loads it at most once, unless it changes
     *                  the list, and uses what an earlier operation loaded if the revision is the same.
     * @param revisions reads the revision of the list
     */
    Snapshot(Loader<T> loader, Predicate<T> keep, TypeRevision list, Revisions revisions) {
        this.loader = loader;
        this.keep = keep;
        this.list = list;
        this.revisions = revisions;
    }

    private boolean frozen;

    // Only on a new, operation-private cache. A controller may change
    // authority rows before all effective targets have been discovered.
    /** Loads the value and keeps it for the life of this snapshot. */
    void freeze() throws Exception {
        value = loader.load();
        frozen = true;
    }

    /**
     * Returns the held value, loading it if needed. A load that overlaps an invalidation is repeated a limited number
     * of times and is not kept. A scope operation never uses that value, as an event may not have cleared it yet. It
     * loads its own every time, or goes by the revision if this is a list that has one.
     */
    T get() throws Exception {
        if (frozen) return value;
        // A fenced operation can read its own uncommitted writes. Never
        // publish those objects (including mutable maps) to another caller.
        if (IndexTrust.protectedOperation())
            return list == null ? loader.load() : OperationValues.reuse(this, this::current, keep);
        T loaded = null;
        for (int i = 0; i < MAX_LOADS; i++) {
            long before;
            synchronized (this) {
                if (value != null) return value;
                before = version;
            }
            loaded = loader.load();
            synchronized (this) {
                if (version == before) {
                    if (keep.test(loaded)) value = loaded;
                    return loaded;
                }
            }
        }
        return loaded;
    }

    /** Returns the value for an operation, loading it unless an earlier operation did at the same revision. */
    private T current() throws Exception {
        // Its own change is uncommitted, and the revision it raised may be given to another change.
        if (OperationValues.changed(list)) return loader.load();
        var revision = revisions.read(list);
        if (revision == null) return loader.load();
        long before;
        synchronized (this) {
            if (committed != null && committed.revision() == revision) return committed.value();
            before = releases;
        }
        var loaded = loader.load();
        synchronized (this) {
            if (releases == before && keep.test(loaded)) committed = new Committed<>(revision, loaded);
        }
        return loaded;
    }

    /** Returns the value if it's loaded, otherwise {@code null}. */
    T loaded() {
        return value;
    }

    /** Discards the value that readers share, so that a load already running is not kept. */
    void clear() {
        forget();
        synchronized (this) {
            version++;
            value = null;
        }
    }

    /**
     * Discards the value that operations share, so that a load already running is not kept. The revision makes this
     * unnecessary unless the list was changed without raising it, as a server from before the revisions does.
     */
    synchronized void release() {
        releases++;
        committed = null;
    }

    /** Discards only the value that the scope operation on this thread holds. */
    void forget() {
        OperationValues.forget(this);
    }
}
