package org.chthonios.core.model.message;

import org.springframework.util.MimeTypeUtils;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.StringNode;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.util.HashMap;
import java.util.Map;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Strict inbound message decoding, independent of application-wide Jackson customizations. */
public final class MessageInput {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    private MessageInput() {}

    // Jackson deepCopy retains embedded Java objects and byte arrays. Freeze those as wire JSON
    // while copying ordinary JSON directly, without a second decoding pass over inbound messages.
    /** Copies JSON so that later changes to the original have no effect. */
    static JsonNode snapshot(JsonNode node) {
        if (node.isObject()) {
            var copy = JSON.createObjectNode();
            node.properties().forEach(field -> copy.set(field.getKey(), snapshot(field.getValue())));
            return copy;
        }
        if (node.isArray()) {
            var copy = JSON.createArrayNode();
            node.values().forEach(item -> copy.add(snapshot(item)));
            return copy;
        }
        if (node.isPojo() || node.isBinary()) {
            try {
                return JSON.readTree(JSON.writeValueAsBytes(node));
            } catch (JacksonException invalid) {
                throw new IllegalArgumentException("Invalid embedded message value");
            }
        }
        return node.deepCopy();
    }

    /** Public HTTP accepts UTF-8 text/plain as well. Bus consumers always specify application/json. */
    public static MessageRequest decode(byte[] body, String contentType) {
        if (body == null || contentType == null) throw new IllegalArgumentException("Missing message input");
        try {
            var type = MimeTypeUtils.parseMimeType(contentType);
            if (type.getCharset() != null && !UTF_8.equals(type.getCharset())) throw new IllegalArgumentException();
            String wire = UTF_8.newDecoder().decode(ByteBuffer.wrap(body)).toString();
            if (MimeTypeUtils.TEXT_PLAIN.equalsTypeAndSubtype(type)) {
                return new MessageRequest(Map.of("content", StringNode.valueOf(wire)));
            }
            if (!MimeTypeUtils.APPLICATION_JSON.equalsTypeAndSubtype(type)) throw new IllegalArgumentException();
            var value = JSON.readTree(wire);
            if (value.isString()) return new MessageRequest(Map.of("content", value));
            if (!value.isObject()) throw new IllegalArgumentException();
            var fields = new HashMap<String, JsonNode>();
            value.properties().forEach(field -> fields.put(field.getKey(), field.getValue()));
            return new MessageRequest(fields);
        } catch (CharacterCodingException | JacksonException | IllegalArgumentException invalid) {
            throw new IllegalArgumentException("Invalid message input");
        }
    }
}
