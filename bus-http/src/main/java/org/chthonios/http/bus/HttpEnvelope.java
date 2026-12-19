package org.chthonios.http.bus;

import org.apache.camel.Exchange;
import org.chthonios.core.conf.jackson.JacksonConf;
import org.chthonios.core.model.HttpFailure;
import org.chthonios.core.model.HttpRequestContext;
import org.chthonios.core.model.HttpResponseContext;
import org.chthonios.http.conf.AdapterDefinition;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.chthonios.core.bus.Headers.*;

/** The only JSON boundary. Split children share the parent's reply budget. */
final class HttpEnvelope {
    private static final String BUDGET = HttpEnvelope.class.getName() + ".budget";
    static final HttpResponseContext INVALID = new HttpResponseContext(null, Map.of(), null, null, null,
            new HttpFailure("INVALID_REQUEST", "Invalid HTTP request"));
    private static final JsonMapper JSON = new JacksonConf().objectMapper().rebuild()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS,
                    DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
    private static final String ERROR = "HTTP adapter exchange failed";

    private HttpEnvelope() {}

    /** Reads and checks a request or batch from the bus. */
    static void read(Exchange exchange, AdapterDefinition adapter, boolean batch) {
        var message = exchange.getMessage();
        var headers = message.getHeaders();
        clean(exchange);
        HttpDispatch.validate(headers, adapter, batch);
        int limit = adapter.limits().maxMessageBytes();
        JsonNode root;
        try {
            String wire = switch (message.getBody()) {
                case String text when text.length() <= limit
                        && UTF_8.newEncoder().encode(CharBuffer.wrap(text)).remaining() <= limit -> text;
                case byte[] bytes when bytes.length <= limit -> UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
                case null, default -> throw invalid();
            };
            root = JSON.readTree(wire);
        } catch (JacksonException | CharacterCodingException malformed) {
            throw invalid();
        }
        if (batch) {
            if (!root.isArray() || root.size() > adapter.limits().maxBatchSize()) throw invalid();
            var items = new ArrayList<>(root.size());
            for (var node : root) items.add(item(node));
            exchange.setProperty(BUDGET, new Budget(items.size(), limit));
            message.setBody(items);
        } else {
            if (!root.isObject()) throw invalid();
            message.setBody(item(root));
        }
    }

    // Jackson normally coerces numbers to strings and enum ordinals. Don't coerce wire fields.
    private static Object item(JsonNode node) {
        if (!node.isObject()) return INVALID;
        for (var field : node.properties()) {
            var value = field.getValue();
            if (value.isNull()) continue;
            boolean valid = switch (field.getKey()) {
                case "body" -> true;
                case "headers", "queryParams" -> value.isObject() && value.valueStream().allMatch(JsonNode::isString);
                case "encoding", "responseEncoding" -> value.isString()
                        && List.of("json", "UTF-8", "base64").contains(value.stringValue());
                case "path", "method", "contentType" -> value.isString();
                default -> false;
            };
            if (!valid) return INVALID;
        }
        try {
            return JSON.treeToValue(node, HttpRequestContext.class);
        } catch (JacksonException invalid) {
            return INVALID;
        }
    }

    // Non-streaming split may queue a completed child behind an earlier slow one.
    // Charge it before returning to Camel. Never retain an over-budget payload.
    /** Sets the result of one request. A batch that grows too large gets a failure instead. */
    static void complete(Exchange exchange, HttpResponseContext result) {
        var budget = exchange.getProperty(BUDGET, Budget.class);
        if (budget != null && !budget.retain(result)) result = INVALID;
        exchange.getMessage().setBody(result);
    }

    private record Budget(int count, AtomicLong remaining) {
        Budget(int count, int limit) {
            // Array brackets and separators.
            this(count, new AtomicLong(limit - 2L - Math.max(0, count - 1)));
        }

        /** Counts a result against the space left for the reply. Returns whether it fits. */
        boolean retain(HttpResponseContext result) {
            if (remaining.get() < 0) return false;
            var size = new WireOutput(null, Long.MAX_VALUE);
            JSON.writeValue(size, result);
            return remaining.addAndGet(-size.bytes) >= 0;
        }
    }

    /** Count a child without copying it, or buffer the final reply up to its byte limit. */
    private static final class WireOutput extends OutputStream {
        private final ByteArrayOutputStream buffer;
        private final long limit;
        private long bytes;

        WireOutput(ByteArrayOutputStream buffer, long limit) {
            this.buffer = buffer;
            this.limit = limit;
        }

        @Override public void write(int value) {
            if (++bytes > limit) throw invalid();
            if (buffer != null) buffer.write(value);
        }

        @Override public void write(byte[] data, int start, int length) {
            bytes += length;
            if (bytes > limit) throw invalid();
            if (buffer != null) buffer.write(data, start, length);
        }
    }

    /** Writes the reply as JSON within the adapter's size limit. */
    static void write(Exchange exchange, AdapterDefinition adapter, boolean batch) {
        var message = exchange.getMessage();
        var body = message.getBody();
        if (batch) {
            var budget = (Budget) exchange.removeProperty(BUDGET);
            if (budget == null || budget.remaining.get() < 0 || !(body instanceof List<?> results)
                    || results.size() != budget.count || !results.stream().allMatch(HttpResponseContext.class::isInstance))
                throw invalid();
        } else if (!(body instanceof HttpResponseContext)) throw invalid();

        var buffer = new ByteArrayOutputStream();
        JSON.writeValue(new WireOutput(buffer, adapter.limits().maxMessageBytes()), body);
        clean(exchange);
        message.setBody(buffer.toString(UTF_8));
    }

    /** Replaces the reply with a general error that reveals no details. */
    static void fail(Exchange exchange) {
        exchange.removeProperty(BUDGET);
        exchange.removeProperty(Exchange.EXCEPTION_CAUGHT);
        clean(exchange);
        var message = exchange.getMessage();
        message.setHeader(EXCEPTION, IllegalArgumentException.class.getName());
        message.setHeader(EXCEPTION_MESSAGE, ERROR);
        message.setBody(ERROR);
    }

    private static void clean(Exchange exchange) {
        var message = exchange.getMessage();
        Object id = message.getHeader(CORRELATION_ID);
        message.setHeaders(Map.of(CORRELATION_ID, id instanceof String s && !s.isEmpty() ? s : UUID.randomUUID().toString()));
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException(ERROR);
    }
}
