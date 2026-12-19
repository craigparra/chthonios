package org.chthonios.notify.types;

import org.chthonios.core.model.user.ChannelChoice;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** What one notification type says to do at each severity: the default channels in order, and the floor. */
public final class TypePolicy {
    private final Map<String, List<ChannelChoice>> defaults;
    private final Map<String, Set<String>> floors;

    TypePolicy(Map<String, List<ChannelChoice>> defaults, Map<String, Set<String>> floors) {
        this.defaults = defaults;
        this.floors = floors;
    }

    /** The default channels for the severity, in order; empty when the type names none. */
    public List<ChannelChoice> defaults(String severity) {
        return defaults.getOrDefault(known(severity), List.of());
    }

    /** The transports of which at least one must be reached at the severity; empty when there is no floor. */
    public Set<String> floor(String severity) {
        return floors.getOrDefault(known(severity), Set.of());
    }

    private static String known(String severity) {
        if (severity == null || !TypeCatalog.SEVERITIES.contains(severity)) throw new IllegalArgumentException("Unknown severity");
        return severity;
    }

    @Override public String toString() { return "TypePolicy"; }
}
