package org.chthonios.core.model.user;

import java.util.Map;

/**
 * A person's notification preferences, by type ({@code <service>/<event>} or {@code <service>/*}). Version 0 means
 * nothing is stored; otherwise it is the stored document's version.
 */
public record UserPreferences(Map<String, TypePreference> types, long version) {
    /** Copies the preferences. */
    public UserPreferences {
        types = types == null ? Map.of() : Map.copyOf(types);
    }
}
