package org.chthonios.core.model.notify;

import tools.jackson.databind.JsonNode;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Predicate;

/**
 * The text of a notification and, per transport, extra message fields for that transport from an allow-list:
 * {@code mail} takes {@code subject} (a string) and {@code html} (a boolean: {@code true} sends the text as HTML),
 * {@code inbox} takes {@code subject} (a string) and {@code data} (any JSON value), and {@code sms} and {@code im} take
 * none. Callers never choose destinations or senders, so anything else (such as {@code to}, {@code cc}, {@code bcc},
 * {@code from} or {@code replyTo}) is refused, as is an allowed field of the wrong type.
 */
public record NotifyContent(String text, Map<String, JsonNode> extensions) {
    private static final Predicate<JsonNode> STRING = JsonNode::isString;
    private static final Map<String, Map<String, Predicate<JsonNode>>> ALLOWED = Map.of(
            "mail", Map.of("subject", STRING, "html", JsonNode::isBoolean),
            "inbox", Map.of("subject", STRING, "data", node -> true),
            "sms", Map.of(),
            "im", Map.of());

    /** Requires text and copies the extensions. */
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
            var allowed = ALLOWED.get(entry.getKey());
            for (var field : value.properties()) {
                if (!allowed.containsKey(field.getKey())) {
                    throw new IllegalArgumentException("Unsupported field in notification extensions");
                }
                if (!allowed.get(field.getKey()).test(field.getValue())) {
                    throw new IllegalArgumentException("Invalid field in notification extensions");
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
