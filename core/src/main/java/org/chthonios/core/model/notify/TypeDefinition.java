package org.chthonios.core.model.notify;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One notification type: per severity, the default channels in order (each {@code transport} or
 * {@code transport:provider}) and the floor, the transports of which at least one must be reached.
 */
public record TypeDefinition(Map<String, List<String>> defaults, Map<String, Set<String>> floors) {
    public TypeDefinition {
        defaults = copy(defaults, List::copyOf);
        floors = copy(floors, Set::copyOf);
    }

    private static <V> Map<String, V> copy(Map<String, V> source, java.util.function.UnaryOperator<V> inner) {
        if (source == null) return Map.of();
        var copy = new LinkedHashMap<String, V>();
        source.forEach((severity, value) -> copy.put(severity, value == null ? null : inner.apply(value)));
        return java.util.Collections.unmodifiableMap(copy);
    }
}
