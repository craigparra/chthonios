package org.chthonios.core.model.notify;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * One notification type: per severity, the default channels in order (each {@code transport} or
 * {@code transport:provider}) and the floor, the transports of which at least one must be reached.
 */
public record TypeDefinition(Map<String, List<String>> defaults, Map<String, Set<String>> floors) {
    /** Copies the channels of each severity, keeping their order. */
    public TypeDefinition {
        defaults = copy(defaults, values -> List.copyOf(present(values)));
        floors = copy(floors, values -> Collections.unmodifiableSet(new LinkedHashSet<>(present(values))));
    }

    /** Reads floors as arrays so their order is kept; Jackson would otherwise build an unordered set. */
    @JsonCreator
    static TypeDefinition of(@JsonProperty("defaults") Map<String, List<String>> defaults,
                             @JsonProperty("floors") Map<String, List<String>> floors) {
        Map<String, Set<String>> ordered = null;
        if (floors != null) {
            ordered = new LinkedHashMap<>();
            for (var entry : floors.entrySet()) {
                ordered.put(entry.getKey(), entry.getValue() == null ? null : new LinkedHashSet<>(entry.getValue()));
            }
        }
        return new TypeDefinition(defaults, ordered);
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
