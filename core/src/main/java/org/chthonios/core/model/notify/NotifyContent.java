package org.chthonios.core.model.notify;

import tools.jackson.databind.JsonNode;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * The text of a notification and, per transport, extra message fields for that transport from an allow-list:
 * {@code mail} takes {@code subject} and {@code html}, {@code inbox} takes {@code subject} and {@code data}, and
 * {@code sms} and {@code im} take none. Callers never choose destinations or senders, so anything else (such as
 * {@code to}, {@code cc}, {@code bcc}, {@code from} or {@code replyTo}) is refused.
 */
public record NotifyContent(String text, Map<String, JsonNode> extensions) {
    private static final Map<String, Set<String>> ALLOWED = Map.of(
            "mail", Set.of("subject", "html"),
            "inbox", Set.of("subject", "data"),
            "sms", Set.of(),
            "im", Set.of());

    public NotifyContent {
        if (text == null || text.isBlank()) throw new IllegalArgumentException("Missing notification text");
        extensions = copy(extensions);
    }

    private static Map<String, JsonNode> copy(Map<String, JsonNode> source) {
        if (source == null) return Map.of();
        var copy = new LinkedHashMap<String, JsonNode>();
        for (var entry : source.entrySet()) {
            var value = entry.getValue();
            if (entry.getKey() == null || !ALLOWED.containsKey(entry.getKey())) {
                throw new IllegalArgumentException("Unknown transport in notification extensions");
            }
            if (value == null || !value.isObject()) {
                throw new IllegalArgumentException("Notification extensions must be JSON objects");
            }
            for (String name : value.propertyNames()) {
                if (!ALLOWED.get(entry.getKey()).contains(name)) {
                    throw new IllegalArgumentException("Unsupported field in notification extensions");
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
