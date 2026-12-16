package org.chthonios.knative.bus;

import org.chthonios.knative.model.Publication;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpRequest;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Binary CloudEvents 1.0 over HTTP. Only selected metadata can cross the transport boundary. */
public final class BinaryCloudEvents {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String EVENT = "x-chth-iac-event-";
    private static final Set<String> EXTENSIONS = Set.of("ce-verb", "x-chth-causation-id",
            EVENT + "id", EVENT + "resource-id", EVENT + "timestamp", EVENT + "api-version",
            EVENT + "kind", EVENT + "namespace", EVENT + "name", EVENT + "verb");

    private BinaryCloudEvents() { }

    public static HttpRequest.BodyPublisher encode(Publication event) {
        return HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(event.data()));
    }

    public static Map<String, String> headers(Publication event) {
        var headers = new HashMap<String, String>();
        headers.put("content-type", "application/json");
        headers.put("ce-specversion", "1.0");
        headers.put("ce-source", validated(event.source()));
        headers.put("ce-id", validated(event.id()));
        headers.put("ce-type", validated(event.type()));
        headers.put("ce-cid", validated(event.correlationId()));
        headers.put("x-chth-correlation-id", event.correlationId());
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
        // CloudEvents HTTP binding §3.1.3.2. Compare logical values first, then escape
        // the three reserved characters in our printable ASCII subset exactly once.
        headers.replaceAll((name, value) -> name.startsWith("ce-")
                ? value.replace("%", "%25").replace(" ", "%20").replace("\"", "%22")
                : value);
        return Map.copyOf(headers);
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
