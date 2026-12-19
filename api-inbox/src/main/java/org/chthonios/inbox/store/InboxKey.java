package org.chthonios.inbox.store;

/** Use the exact authenticated subject for PERSONAL and the configured name for NAMED. */
public record InboxKey(String realm, Kind kind, String name) {
    /** Whether an inbox belongs to one person or is shared. */
    public enum Kind { PERSONAL, NAMED }

    /** Requires a realm, kind and name. */
    public InboxKey {
        if (realm == null || realm.isBlank() || kind == null || name == null || name.isBlank()) {
            throw new IllegalArgumentException("Invalid inbox key");
        }
    }

    @Override public String toString() {
        return "InboxKey[kind=" + kind + "]";
    }
}
