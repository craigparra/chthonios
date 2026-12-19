package org.chthonios.core.model.message;

import com.fasterxml.jackson.annotation.JsonValue;
import tools.jackson.databind.JsonNode;

import java.util.HashMap;
import java.util.Map;

/** Root message attributes. Only omission inherits a value from a wider scope. */
public record MessageRequest(Map<String, JsonNode> fields) {
    /** Copies the fields and checks their names. */
    public MessageRequest {
        if (fields == null) throw new IllegalArgumentException("Missing message fields");
        fields = snapshot(fields);
        checkFields(fields.entrySet(), "transports");
    }

    private static Map<String, JsonNode> snapshot(Map<String, JsonNode> source) {
        var copy = new HashMap<String, JsonNode>();
        source.forEach((key, value) -> {
            if (key == null || value == null) throw new IllegalArgumentException("Invalid message field");
            copy.put(key, MessageInput.snapshot(value));
        });
        return Map.copyOf(copy);
    }

    // Traverse only the envelope. A provider's opaque JSON value can itself contain nulls.
    private static void checkFields(Iterable<Map.Entry<String, JsonNode>> fields, String selector) {
        for (var field : fields) {
            var value = field.getValue();
            if (value.isNull() || value.isMissingNode()) throw new IllegalArgumentException("Missing message value");
            if (!field.getKey().equals(selector)) continue;
            if (!value.isObject()) throw new IllegalArgumentException("Invalid message selection");
            for (var branch : value.values()) {
                if (!branch.isObject()) throw new IllegalArgumentException("Invalid message branch");
                checkFields(branch.properties(), "transports".equals(selector) ? "providers" : null);
            }
        }
    }

    @Override @JsonValue public Map<String, JsonNode> fields() {
        return snapshot(fields);
    }

    @Override public String toString() {
        return "MessageRequest";
    }
}
