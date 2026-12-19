package org.chthonios.message.spi;

import tools.jackson.databind.JsonNode;

import java.util.HashMap;
import java.util.Map;

/** The resolved transport view, with correlation independent of the execution thread. */
public record MessageContext(Map<String, JsonNode> fields, String correlationId) {
    /** Copies the fields. */
    public MessageContext {
        fields = snapshot(fields);
    }

    @Override public Map<String, JsonNode> fields() { return snapshot(fields); }
    @Override public String toString() { return "MessageContext"; }

    /** Copies message fields so that later changes to the originals have no effect. */
    static Map<String, JsonNode> snapshot(Map<String, JsonNode> fields) {
        var copy = new HashMap<String, JsonNode>();
        fields.forEach((name, value) -> {
            checkJson(value);
            copy.put(name, value.deepCopy());
        });
        return Map.copyOf(copy);
    }

    // deepCopy may retain mutable Java objects and byte arrays. Only wire JSON crosses this boundary.
    private static void checkJson(JsonNode value) {
        if (value == null || value.isPojo() || value.isBinary() || value.isMissingNode()) {
            throw new IllegalArgumentException("Invalid message JSON");
        }
        if (value.isContainer()) value.values().forEach(MessageContext::checkJson);
    }
}
