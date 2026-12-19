package org.chthonios.core.model.notify;

import tools.jackson.databind.JsonNode;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * The text of a notification and, per transport ({@code mail}, {@code sms}, {@code im}, {@code inbox}), extra message
 * fields for that transport. Callers never choose destinations, so an extension may not carry {@code to},
 * {@code transports} or {@code providers}.
 */
public record NotifyContent(String text, Map<String, JsonNode> extensions) {
    private static final Set<String> TRANSPORTS = Set.of("mail", "sms", "im", "inbox");
    private static final Set<String> DESTINATIONS = Set.of("to", "transports", "providers");

    public NotifyContent {
        if (text == null || text.isBlank()) throw new IllegalArgumentException("Missing notification text");
        extensions = copy(extensions);
    }

    private static Map<String, JsonNode> copy(Map<String, JsonNode> source) {
        if (source == null) return Map.of();
        var copy = new LinkedHashMap<String, JsonNode>();
        for (var entry : source.entrySet()) {
            var value = entry.getValue();
            if (entry.getKey() == null || !TRANSPORTS.contains(entry.getKey())) {
                throw new IllegalArgumentException("Unknown transport in notification extensions");
            }
            if (value == null || !value.isObject()) {
                throw new IllegalArgumentException("Notification extensions must be JSON objects");
            }
            for (String name : value.propertyNames()) {
                if (DESTINATIONS.contains(name)) {
                    throw new IllegalArgumentException("Notification extensions may not choose destinations");
                }
            }
            copy.put(entry.getKey(), value.deepCopy());
        }
        return Map.copyOf(copy);
    }

    @Override public String toString() {
        return "NotifyContent[extensions=" + extensions.keySet() + "]";
    }
}
