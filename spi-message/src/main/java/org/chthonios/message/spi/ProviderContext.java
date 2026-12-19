package org.chthonios.message.spi;

import tools.jackson.databind.JsonNode;

import java.util.Map;

/** Only the resolved extension fields of this provider and explicit correlation. */
public record ProviderContext(Map<String, JsonNode> fields, String correlationId) {
    /** Copies the fields. */
    public ProviderContext {
        fields = MessageContext.snapshot(fields);
    }

    @Override public Map<String, JsonNode> fields() { return MessageContext.snapshot(fields); }
    @Override public String toString() { return "ProviderContext"; }
}
