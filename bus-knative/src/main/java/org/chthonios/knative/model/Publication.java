package org.chthonios.knative.model;

import tools.jackson.databind.JsonNode;

import java.util.Map;

/** A binary CloudEvent. Extension keys are full HTTP header names. */
public record Publication(String source, String id, String type, String correlationId,
                          Map<String, String> extensions, JsonNode data) {
    /** Copies the data and extensions, and requires data. */
    public Publication {
        extensions = Map.copyOf(extensions);
        if (data == null || data.isMissingNode()) throw new IllegalArgumentException("Missing publication data");
        data = data.deepCopy();
    }

    @Override
    public JsonNode data() {
        return data.deepCopy();
    }

    @Override
    public String toString() {
        return "Publication[redacted]";
    }
}
