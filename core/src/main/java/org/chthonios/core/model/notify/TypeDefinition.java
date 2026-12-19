package org.chthonios.core.model.notify;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * One notification type: per severity, the default channels in order (each {@code transport} or
 * {@code transport:provider}) and the floor, the transports of which at least one must be reached.
 */
public record TypeDefinition(Map<String, List<String>> defaults, Map<String, Set<String>> floors) {
    public TypeDefinition {
        defaults = copy(defaults, values -> List.copyOf(present(values)));
        floors = copy(floors, values -> Set.copyOf(present(values)));
    }

    private static <V> Map<String, V> copy(Map<String, V> source, UnaryOperator<V> inner) {
        if (source == null) return Map.of();
        var copy = new LinkedHashMap<String, V>();
        for (var entry : source.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) {
                throw new IllegalArgumentException("Missing severity or channels in type definition");
            }
            copy.put(entry.getKey(), inner.apply(entry.getValue()));
        }
        return Collections.unmodifiableMap(copy);
    }

    private static <E, C extends Collection<E>> C present(C values) {
        // Collection.copyOf throws NullPointerException for a null element; refuse it first, with a fixed message.
        for (E value : values) {
            if (value == null) throw new IllegalArgumentException("Missing entry in type definition");
        }
        return values;
    }
}
