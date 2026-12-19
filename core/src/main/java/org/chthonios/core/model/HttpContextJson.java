package org.chthonios.core.model;

import org.chthonios.core.conf.jackson.JacksonConf;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.*;
import tools.jackson.databind.node.NullNode;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Presence-aware binding for the body field only. */
public final class HttpContextJson extends ValueDeserializer<JsonNode> {
    private static final ObjectReader BODY = new JacksonConf().objectMapper()
            .readerFor(JsonNode.class)
            .with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .without(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    @Override public JsonNode deserialize(JsonParser parser, DeserializationContext context) {
        return BODY.readTree(parser);
    }

    @Override public JsonNode getAbsentValue(DeserializationContext context) {
        return null;
    }

    @Override public JsonNode getNullValue(DeserializationContext context) {
        return NullNode.getInstance();
    }

    /** Copies a body, keeping a JSON null apart from no body. */
    static JsonNode snapshot(JsonNode body, HttpEncoding encoding) {
        if (body == null || (body.isNull() && encoding == null)) return null;
        return body.deepCopy();
    }

    /** Copies a map, keeping its order and null values. */
    static <V> Map<String, V> snapshot(Map<String, V> values) {
        return values == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(values));
    }
}
