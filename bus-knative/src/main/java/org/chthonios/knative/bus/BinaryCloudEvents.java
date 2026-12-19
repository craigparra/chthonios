package org.chthonios.knative.bus;

import org.chthonios.knative.model.Publication;
import org.springframework.web.util.UriUtils;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpRequest;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.chthonios.core.bus.Headers.CORRELATION_ID;

/** Binary CloudEvents 1.0 over HTTP. Only selected metadata can cross the transport boundary. */
public final class BinaryCloudEvents {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();
    private static final Pattern JSON_TYPE = Pattern.compile(
            "application/json(?: *; *charset *= *(?:UTF-8|\"UTF-8\"))?", Pattern.CASE_INSENSITIVE);
    private static final Set<String> REQUIRED = Set.of("content-type", "ce-specversion", "ce-source", "ce-id", "ce-type");
    private static final String EVENT = "x-chth-iac-event-";
    private static final Set<String> EXTENSIONS = Set.of("ce-verb", "x-chth-causation-id",
            EVENT + "id", EVENT + "resource-id", EVENT + "timestamp", EVENT + "api-version",
            EVENT + "kind", EVENT + "namespace", EVENT + "name", EVENT + "verb");

    private BinaryCloudEvents() { }

    /** Returns the event's data as the request body. */
    public static HttpRequest.BodyPublisher encode(Publication event) {
        return HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(event.data()));
    }

    /** Returns the event's HTTP headers, with their values encoded as CloudEvents requires. */
    public static Map<String, String> headers(Publication event) {
        var headers = logicalHeaders(event);
        // CloudEvents HTTP binding §3.1.3.2. Compare logical values first, then escape
        // the three reserved characters in our printable ASCII subset exactly once.
        headers.replaceAll((name, value) -> name.startsWith("ce-")
                ? value.replace("%", "%25").replace(" ", "%20").replace("\"", "%22")
                : value);
        return Map.copyOf(headers);
    }

    /** Returns the event's headers before encoding. Refuses invalid values. */
    static Map<String, String> logicalHeaders(Publication event) {
        var headers = new HashMap<String, String>();
        headers.put("content-type", "application/json");
        headers.put("ce-specversion", "1.0");
        headers.put("ce-source", validated(event.source()));
        headers.put("ce-id", validated(event.id()));
        headers.put("ce-type", validated(event.type()));
        headers.put("ce-cid", validated(event.correlationId()));
        headers.put(CORRELATION_ID, event.correlationId());
        try {
            URI.create(event.source());
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException("Invalid CloudEvent source");
        }
        event.extensions().forEach((key, value) -> {
            String name = key.toLowerCase(Locale.ROOT);
            if (headers.containsKey(name)) throw new IllegalArgumentException("Duplicate CloudEvent header");
            if (EXTENSIONS.contains(name)) headers.put(name, validated(value));
        });
        check(headers, EVENT + "id", event.id());
        check(headers, EVENT + "verb", headers.get("ce-verb"));
        if (headers.containsKey(EVENT + "timestamp") && !headers.get(EVENT + "timestamp").matches("[0-9]+")) {
            throw new IllegalArgumentException("Invalid publication timestamp");
        }
        if (headers.keySet().stream().anyMatch(name -> name.startsWith(EVENT))) {
            var data = event.data();
            check(headers, EVENT + "api-version", data.path("apiVersion").asString(null));
            check(headers, EVENT + "kind", data.path("kind").asString(null));
            check(headers, EVENT + "namespace", data.at("/metadata/namespace").asString(null));
            check(headers, EVENT + "name", data.at("/metadata/name").asString(null));
            if (data.has("id")) check(headers, EVENT + "resource-id", data.get("id").asString(null));
        }
        return headers;
    }

    /** Reads an event from its headers and body. */
    public static Publication decode(Map<String, List<String>> headers, byte[] body) {
        return parseHeaders(headers).decode(body);
    }

    /** Allow a receiver to check the grant against the logical source before it reads the body. */
    public static Inbound parseHeaders(Map<String, List<String>> headers) {
        var selected = new HashMap<String, String>();
        headers.forEach((key, values) -> {
            String name = key.toLowerCase(Locale.ROOT);
            if (!REQUIRED.contains(name) && !EXTENSIONS.contains(name)
                    && !name.equals("ce-cid") && !name.equals(CORRELATION_ID)) return;
            if (values.size() != 1 || selected.containsKey(name)) {
                throw new IllegalArgumentException("Ambiguous CloudEvent header");
            }
            String value = validated(values.getFirst());
            selected.put(name, name.startsWith("ce-") ? attribute(value) : value);
        });
        if (!selected.keySet().containsAll(REQUIRED) || !"1.0".equals(selected.get("ce-specversion"))
                || !JSON_TYPE.matcher(selected.get("content-type")).matches()) {
            throw new IllegalArgumentException("Expected binary CloudEvents 1.0 JSON");
        }
        String correlation = selected.getOrDefault("ce-cid", selected.get(CORRELATION_ID));
        if (correlation == null) correlation = UUID.randomUUID().toString();
        check(selected, CORRELATION_ID, correlation);
        var extensions = new HashMap<>(selected);
        extensions.keySet().retainAll(EXTENSIONS);
        return new Inbound(selected.get("ce-source"), selected.get("ce-id"), selected.get("ce-type"),
                correlation, Map.copyOf(extensions));
    }

    /** An event's checked headers, before its body is read. */
    public record Inbound(String source, String id, String type, String correlation, Map<String, String> extensions) {
        /** Reads the body and returns the event. Refuses a body that is not UTF-8 JSON. */
        public Publication decode(byte[] body) {
            try {
                String json = UTF_8.newDecoder().decode(ByteBuffer.wrap(body)).toString();
                var event = new Publication(source, id, type, correlation, extensions, JSON.readTree(json));
                logicalHeaders(event); // Apply the same identity and resource checks as the producer.
                return event;
            } catch (CharacterCodingException | JacksonException invalid) {
                throw new IllegalArgumentException("Invalid UTF-8 JSON");
            }
        }
    }

    // HTTP quoted-pairs are removed before percent decoding. '+' is a literal attribute character.
    private static String attribute(String value) {
        if (value.startsWith("\"")) {
            int end = value.length() - 1;
            if (end == 0 || value.charAt(end) != '"') throw new IllegalArgumentException("Invalid quoted attribute");
            var unquoted = new StringBuilder();
            for (int i = 1; i < end; i++) {
                char c = value.charAt(i);
                if (c == '"') throw new IllegalArgumentException("Unexpected quote");
                if (c == '\\') {
                    if (++i == end) throw new IllegalArgumentException("Invalid quoted pair");
                    c = value.charAt(i);
                }
                unquoted.append(c);
            }
            value = unquoted.toString();
        } else if (value.contains("\"")) {
            throw new IllegalArgumentException("Unexpected quote");
        }
        return validated(UriUtils.decode(value, UTF_8));
    }

    private static void check(Map<String, String> headers, String name, String expected) {
        if (headers.containsKey(name) && !headers.get(name).equals(expected)) {
            throw new IllegalArgumentException("Conflicting CloudEvent metadata");
        }
    }

    private static String validated(String value) {
        if (value == null || value.isEmpty() || !value.equals(value.trim())
                || value.chars().anyMatch(c -> c < 32 || c > 126 || c == ',')) {
            throw new IllegalArgumentException("Invalid CloudEvent header");
        }
        return value;
    }
}
