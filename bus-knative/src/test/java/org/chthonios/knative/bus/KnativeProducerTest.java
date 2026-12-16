package org.chthonios.knative.bus;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import org.apache.camel.impl.DefaultCamelContext;
import org.chthonios.knative.conf.KnativeProperties;
import org.chthonios.knative.model.Publication;
import org.chthonios.knative.sdk.Knative;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetSocketAddress;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(OutputCaptureExtension.class)
class KnativeProducerTest {
    private static final String CREDENTIAL = "Bearer synthetic-outbound-secret";
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final DefaultCamelContext camel = new DefaultCamelContext();
    private final LinkedBlockingQueue<Capture> received = new LinkedBlockingQueue<>();
    private final AtomicInteger posts = new AtomicInteger();
    private final CountDownLatch release = new CountDownLatch(1);
    private HttpServer server;
    private KnativeProducerRoutes routes;
    private Knative client;
    private volatile int status = 202;

    record Capture(Headers headers, byte[] body) { }

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                if (exchange.getRequestMethod().equals("POST")) posts.incrementAndGet();
                int response = status;
                received.add(new Capture(exchange.getRequestHeaders(), exchange.getRequestBody().readAllBytes()));
                if (response != 202) release.await(10, SECONDS);
                exchange.getResponseHeaders().set("Location", "/redirected");
                exchange.sendResponseHeaders(response, -1);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
        var settings = new MapConfigurationPropertySource(Map.of(
                "chthonios.service.knative.connections.local.url", "http://127.0.0.1:" + server.getAddress().getPort(),
                "chthonios.service.knative.connections.local.authorization", CREDENTIAL));
        var properties = new Binder(settings).bind("chthonios.service.knative", KnativeProperties.class).get();
        routes = new KnativeProducerRoutes(properties);
        camel.addRoutes(routes);
        camel.start();
        client = new Knative(properties, camel.createProducerTemplate());
    }

    @AfterEach
    void stop() throws Exception {
        release.countDown();
        camel.close();
        routes.close();
        server.stop(0);
    }

    private Publication event(JsonNode data, Map<String, String> extensions) {
        return new Publication("urn:chthonios:test", "p1", "review", "c1", extensions, data);
    }

    @Test
    void preservesWireIdentity() throws Exception {
        for (JsonNode data : List.of(mapper.readTree("{\"text\":\"café\"}"),
                mapper.valueToTree("escaped \" \\ \n"), mapper.readTree("[1,true]"), mapper.readTree("null"))) {
            client.send("local", event(data, Map.of("Ce-Verb", "update", "x-chth-causation-id", "cause",
                    "Authorization", "caller-credential", "Cookie", "session", "CamelHttpUri", "untrusted",
                    "x-chth-iam-subject", "untrusted", "x-chth-iac-event-execute-context", "secret")));
            Capture request = received.poll(5, SECONDS);
            assertNotNull(request);
            Headers captured = request.headers();
            byte[] body = request.body();
            assertEquals("p1", captured.getFirst("ce-id"));
            assertEquals("1.0", captured.getFirst("ce-specversion"));
            assertEquals(data, mapper.readTree(body));
            assertEquals("application/json", captured.getFirst("Content-Type"));
            assertEquals("urn:chthonios:test", captured.getFirst("ce-source"));
            assertEquals("review", captured.getFirst("ce-type"));
            assertEquals("c1", captured.getFirst("ce-cid"));
            assertEquals("c1", captured.getFirst("x-chth-correlation-id"));
            assertEquals("cause", captured.getFirst("x-chth-causation-id"));
            assertEquals(List.of("update"), captured.get("ce-verb"));
            assertEquals(List.of(CREDENTIAL), captured.get("authorization"));
            assertNull(captured.getFirst("Cookie"));
            assertNull(captured.getFirst("CamelHttpUri"));
            assertNull(captured.getFirst("x-chth-iam-subject"));
            assertNull(captured.getFirst("x-chth-iac-event-execute-context"));
        }
        assertEquals(4, posts.get());
    }

    @Test
    void escapesCloudEventAttributesOnceAfterMatchingLogicalHeaders() throws Exception {
        var event = new Publication("urn:chthonios:orders%20test", "p%41", "review \"fact\"", "a+b %42",
                Map.of("ce-verb", "request review", "x-chth-iac-event-id", "p%41",
                        "x-chth-iac-event-verb", "request review"), mapper.createObjectNode());
        client.send("local", event);
        var request = received.poll(5, SECONDS);
        assertNotNull(request);
        var captured = request.headers();
        assertEquals("p%2541", captured.getFirst("ce-id"));
        assertEquals("urn:chthonios:orders%2520test", captured.getFirst("ce-source"));
        assertEquals("review%20%22fact%22", captured.getFirst("ce-type"));
        assertEquals("request%20review", captured.getFirst("ce-verb"));
        assertEquals("a+b%20%2542", captured.getFirst("ce-cid"));
        assertEquals("a+b %42", captured.getFirst("x-chth-correlation-id"));
        assertEquals("p%41", captured.getFirst("x-chth-iac-event-id"));
        assertEquals("request review", captured.getFirst("x-chth-iac-event-verb"));
    }

    @Test
    void checksOptionalResourceHeaders() {
        var data = mapper.readTree("""
                {"apiVersion":"example.org/v1","kind":"Fact","metadata":{"namespace":"orders","name":"invoice"}}
                """);
        var extensions = Map.of("ce-verb", "update", "x-chth-iac-event-verb", "update",
                "x-chth-iac-event-id", "p1", "x-chth-iac-event-resource-id", "r1",
                "x-chth-iac-event-api-version", "example.org/v1", "x-chth-iac-event-kind", "Fact",
                "x-chth-iac-event-namespace", "orders", "x-chth-iac-event-name", "invoice",
                "x-chth-iac-event-timestamp", "1700000000000");
        var headers = BinaryCloudEvents.headers(event(data, extensions));
        extensions.forEach((key, value) -> assertEquals(value, headers.get(key)));
        for (String key : List.of("verb", "id", "api-version", "kind", "namespace", "name", "timestamp")) {
            var conflicting = new HashMap<>(extensions);
            conflicting.put("x-chth-iac-event-" + key, "other");
            assertThrows(IllegalArgumentException.class, () -> client.send("local", event(data, conflicting)));
        }
        assertEquals(0, posts.get());
    }

    @Test
    void refusesBeforeHandoff() throws Exception {
        var data = mapper.createObjectNode();
        assertThrows(IllegalArgumentException.class, () -> client.send("unknown", event(data, Map.of())));
        for (var extensions : List.of(Map.of("Ce-Id", "p1"), Map.of("ce-verb", "a", "CE-VERB", "a"),
                Map.of("ce-cid", "other"), Map.of("X-CHTH-Correlation-id", "other"),
                Map.of("ce-verb", "create\r\nCookie: caller"), Map.of("x-chth-iac-event-id", "other"))) {
            assertThrows(IllegalArgumentException.class, () -> client.send("local", event(data, extensions)));
        }
        camel.getRouteController().stopRoute("knative-producer");
        assertThrows(IllegalStateException.class, () -> client.send("local", event(data, Map.of())));
        assertEquals(0, posts.get());
    }

    @Test
    void acceptsWhileBlockedAndCountsFailureOnce(CapturedOutput output) throws Exception {
        status = 307;
        var event = event(mapper.valueToTree("synthetic-sensitive-content"), Map.of());
        client.send("local", event);
        assertNotNull(received.poll(5, SECONDS));
        assertEquals(0, routes.failureCount());

        var data = mapper.createObjectNode().put("value", "original");
        var extensions = new HashMap<>(Map.of("ce-verb", "create"));
        client.send("local", event(data, extensions));
        data.put("value", "changed");
        extensions.clear();
        status = 202;
        release.countDown();
        var second = received.poll(5, SECONDS);
        assertNotNull(second);
        assertEquals(1, routes.failureCount());
        assertEquals(2, posts.get());
        assertEquals("create", second.headers().getFirst("ce-verb"));
        assertEquals("original", mapper.readTree(second.body()).get("value").asString());
        assertTrue(output.getAll().contains("Knative HTTP delivery failed"));
        assertFalse(output.getAll().contains(CREDENTIAL));
        assertFalse(output.getAll().contains("synthetic-sensitive-content"));
    }
}
