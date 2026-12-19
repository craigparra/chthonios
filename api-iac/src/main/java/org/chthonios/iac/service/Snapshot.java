package org.chthonios.iac.service;

import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import org.chthonios.iac.service.scope.IndexTrust;
import org.chthonios.iac.service.scope.OperationValues;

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

    /** Loads to attempt while changes keep arriving, before returning one without keeping it. */
    private static final int MAX_LOADS = 3;

    private final Loader<T> loader;
    private final Predicate<T> keep;
    private final BooleanSupplier reusable;
    private volatile T value;
    private long version;

    /**
     * @param loader loads the value
     * @param keep   whether to keep a loaded value, or load again on the next read
     */
    Snapshot(Loader<T> loader, Predicate<T> keep) {
        this(loader, keep, () -> false);
    }

    /**
     * @param loader   loads the value
     * @param keep     whether to keep a loaded value, or load again on the next read
     * @param reusable whether a scope operation may load the value once and read it again. Every change that an
     *                 operation makes to the value's rows must then {@link #forget} it.
     */
    Snapshot(Loader<T> loader, Predicate<T> keep, BooleanSupplier reusable) {
        this.loader = loader;
        this.keep = keep;
        this.reusable = reusable;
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
     * of times and is not kept. A scope operation never uses the shared value: it loads its own, every time unless the
     * snapshot is reusable.
     */
    T get() throws Exception {
        if (frozen) return value;
        // A fenced operation can read its own uncommitted writes. Never
        // publish those objects (including mutable maps) to another caller.
        if (IndexTrust.protectedOperation())
            return reusable.getAsBoolean() ? OperationValues.reuse(this, loader::load, keep) : loader.load();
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

    /** Returns the value if it's loaded, otherwise {@code null}. */
    T loaded() {
        return value;
    }

    /** Discards the value, so that a load already running is not kept. */
    void clear() {
        forget();
        synchronized (this) {
            version++;
            value = null;
        }
    }

    /** Discards only the value that the scope operation on this thread holds. */
    void forget() {
        OperationValues.forget(this);
    }
}
