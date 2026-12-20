package org.chthonios.iac.service.scope;

import java.util.concurrent.Callable;
import java.util.function.Predicate;

/**
 * Values that the scope operation on this thread has loaded and can use again.
 *
 * <p>An operation runs in one serializable transaction, so loading a value again gives a different answer only after
 * the operation itself changes the rows. Whoever captures such a change must {@link #forget} the value. A value can
 * hold uncommitted rows, so it's never shared, and it goes when the attempt ends.</p>
 */
public final class OperationValues {

    private OperationValues() {}

    /**
     * Returns the value that the active operation holds for a key, loading it if needed. Always loads when no
     * operation is active.
     *
     * @param key  identifies the value, by identity
     * @param load loads the value
     * @param keep whether to hold a loaded value, or load again on the next read
     */
    @SuppressWarnings("unchecked")
    public static <T> T reuse(Object key, Callable<T> load, Predicate<T> keep) throws Exception {
        var operation = ScopeOperation.active();
        if (operation == null) return load.call();
        var held = (T) operation.values().get(key);
        if (held != null) return held;
        // Loading one kind can read another, so this can't be computeIfAbsent.
        var loaded = load.call();
        if (keep.test(loaded)) operation.values().put(key, loaded);
        return loaded;
    }

    /** Returns whether the active operation has changed a list, so that what it loads must not be shared. */
    public static boolean changed(TypeRevision list) {
        var operation = ScopeOperation.active();
        return operation != null && operation.changes(list);
    }

    /** Drops what the active operation holds for a key. Does nothing when no operation is active. */
    public static void forget(Object key) {
        var operation = ScopeOperation.active();
        if (operation != null) operation.values().remove(key);
    }
}
