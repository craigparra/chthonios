package org.chthonios.core.model.notify;

/** A group to notify, by the directory's name; {@code expand} also notifies each member. */
public record GroupTarget(String name, boolean expand) {
    /** Requires a name. */
    public GroupTarget {
        if (name == null || name.isBlank()) throw new IllegalArgumentException("Invalid group target");
    }
}
