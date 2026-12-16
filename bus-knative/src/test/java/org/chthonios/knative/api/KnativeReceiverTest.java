package org.chthonios.knative.api;

import com.sun.net.httpserver.HttpServer;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.impl.DefaultCamelContext;
import org.chthonios.knative.bus.BinaryCloudEvents;
import org.chthonios.knative.bus.KnativeConsumerRoutes;
import org.chthonios.knative.bus.KnativeProducerRoutes;
import org.chthonios.knative.conf.KnativeIngress;
import org.chthonios.knative.conf.KnativeProperties;
import org.chthonios.knative.model.Publication;
import org.chthonios.knative.sdk.Knative;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.tomcat.autoconfigure.servlet.TomcatServletWebServerAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.DispatcherServletAutoConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.chthonios.core.bus.Headers.CORRELATION_ID;
import static org.junit.jupiter.api.Assertions.*;

class KnativeReceiverTest {
    private static final String CREDENTIAL = "Bearer synthetic-inbound-secret";
    private static final String SOURCE = "urn:reviews:orders%20team";
    private static final String BODY = "{ \"note\": \"café\" }";
    private final HttpClient http = HttpClient.newHttpClient();
    private final LinkedBlockingQueue<Delivery> deliveries = new LinkedBlockingQueue<>();
    private ConfigurableApplicationContext server;
    private DefaultCamelContext camel;
    private URI url;

    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration({TomcatServletWebServerAutoConfiguration.class, DispatcherServletAutoConfiguration.class})
    @EnableWebMvc
    @Import({KnativeProducerRoutes.class, KnativeConsumerRoutes.class, KnativeApi.class, KnativeIngress.class, Knative.class})
    static class Server {
        @Bean
        DefaultCamelContext context() {
            return new DefaultCamelContext();
        }

        @Bean
        ProducerTemplate producer(DefaultCamelContext context) {
            return context.createProducerTemplate();
        }
    }

    record Delivery(int subscriber, Map<String, Object> headers, String body) {
        String id() {
            return (String) headers.get("ce-id");
        }
    }

    private void start(String... settings) throws Exception {
        server = new SpringApplicationBuilder(Server.class)
                .properties("server.port=0", "server.address=127.0.0.1",
                        "logging.level.org.springframework.web.servlet.PageNotFound=ERROR",
                        "chthonios.service.knative.receiver.grants[0].source=" + SOURCE,
                        "chthonios.service.knative.receiver.grants[0].authorization=" + CREDENTIAL,
                        "chthonios.service.knative.receiver.max-bytes=64")
                .run(settings);
        var receiver = server.getBean(KnativeProperties.class).receiver();
        url = URI.create("http://127.0.0.1:" + server.getEnvironment().getProperty("local.server.port") + receiver.path());
        camel = server.getBean(DefaultCamelContext.class);
        for (var route : server.getBeansOfType(RouteBuilder.class).values()) camel.addRoutes(route);
        for (int i : List.of(1, 2)) {
            camel.addRoutes(new RouteBuilder() {
                @Override
                public void configure() {
                    from(receiver.topic()).process(exchange -> {
                        var message = exchange.getMessage();
                        deliveries.add(new Delivery(i, Map.copyOf(message.getHeaders()), message.getBody(String.class)));
                    });
                }
            });
        }
        camel.start();
    }

    @AfterEach
    void close() throws Exception {
        http.close();
        if (server != null) server.close();
    }

    private HttpRequest.Builder request() {
        return HttpRequest.newBuilder(url).POST(HttpRequest.BodyPublishers.ofString(BODY))
                .header("Content-Type", "application/json; charset=UTF-8")
                .header("ce-source", "urn:reviews:orders%2520team").header("ce-id", "p1")
                .header("ce-specversion", "1.0").header("ce-type", "review.completed")
                .header("ce-cid", "a+b%20%2542").header("ce-verb", "update");
    }

    private HttpResponse<byte[]> send(HttpRequest.Builder request) throws Exception {
        return http.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    @Test
    void acceptsExistingPublication() throws Exception {
        start("--chthonios.service.knative.receiver.enabled=true");
        assertNull(camel.getRoute("knative-producer"));
        assertEquals("/knative/events", url.getPath());
        assertThrows(ClassNotFoundException.class, () -> Class.forName("org.chthonios.iac.service.ResourceService"));
        var response = send(request().header("Authorization", CREDENTIAL)
                .header("Cookie", "secret").header("x-chth-iam-subject", "caller")
                .header("x-chth-iac-event-execute-result", "sensitive").header("CamelHttpUri", "untrusted")
                .header("x-chth-causation-id", "p%41"));
        assertEquals(202, response.statusCode());
        assertEquals(0, response.body().length);
        var subscribers = new HashSet<Integer>();
        for (int i = 0; i < 2; i++) {
            var delivered = deliveries.poll(5, SECONDS);
            assertNotNull(delivered);
            subscribers.add(delivered.subscriber());
            assertEquals("p1", delivered.id());
            assertEquals(SOURCE, delivered.headers().get("ce-source"));
            assertEquals("review.completed", delivered.headers().get("ce-type"));
            assertEquals("a+b %42", delivered.headers().get("ce-cid"));
            assertEquals("a+b %42", delivered.headers().get(CORRELATION_ID));
            assertEquals("p%41", delivered.headers().get("x-chth-causation-id"));
            assertEquals("update", delivered.headers().get("ce-verb"));
            assertEquals(BODY, delivered.body());
            assertFalse(delivered.headers().containsValue(CREDENTIAL));
            for (var forbidden : List.of("authorization", "cookie", "x-chth-iam-subject",
                    "x-chth-iac-event-execute-result", "CamelHttpUri")) {
                assertFalse(delivered.headers().keySet().stream().anyMatch(forbidden::equalsIgnoreCase));
            }
        }
        assertEquals(Set.of(1, 2), subscribers);
    }

    @Test
    void rejectsBeforeHandoff() throws Exception {
        start("--chthonios.service.knative.receiver.enabled=true", "--chthonios.service.knative.receiver.path=/broker");
        assertEquals("/broker", url.getPath());
        assertEquals(403, send(request()).statusCode());
        assertEquals(403, send(request().header("Authorization", "Bearer wrong")).statusCode());
        var valid = request().header("Authorization", CREDENTIAL);
        assertEquals(403, send(valid.copy().setHeader("ce-source", "urn:other")
                .POST(HttpRequest.BodyPublishers.ofString("{"))).statusCode());
        assertEquals(403, send(valid.copy().header("AUTHORIZATION", CREDENTIAL)).statusCode());
        for (var invalid : List.of(valid.copy().setHeader("ce-specversion", "0.3"),
                valid.copy().setHeader("Content-Type", "text/plain"),
                valid.copy().setHeader("Content-Type", "application/cloudevents+json"),
                valid.copy().setHeader("Content-Type", "application/json; charset=UTF-16"),
                valid.copy().setHeader("ce-id", "p1,p1"),
                valid.copy().header("CE-ID", "p1"),
                valid.copy().header("Ce-Cid", "other"),
                valid.copy().header("Ce-VerB", "update"),
                valid.copy().header("CE-source", "urn:reviews:orders%2520team"),
                valid.copy().header(CORRELATION_ID, "other"),
                valid.copy().header("x-chth-iac-event-id", "other"),
                valid.copy().header("x-chth-iac-event-kind", "Event"),
                valid.copy().header("x-chth-causation-id", "a").header("X-CHTH-CAUSATION-ID", "a"))) {
            assertEquals(400, send(invalid).statusCode());
        }
        for (String body : List.of("", " ", "{", "{}{}", "true false", "{\"name\":1,\"name\":2}")) {
            assertEquals(400, send(valid.copy().POST(HttpRequest.BodyPublishers.ofString(body))).statusCode());
        }
        var invalidUtf8 = new byte[]{'"', (byte) 0xc3, '"'};
        assertEquals(400, send(valid.copy().POST(HttpRequest.BodyPublishers.ofByteArray(invalidUtf8))).statusCode());
        var large = ("\"" + "é".repeat(32) + "\"").getBytes(UTF_8);
        assertEquals(413, send(valid.copy().POST(HttpRequest.BodyPublishers.ofByteArray(large))).statusCode());
        assertEquals(413, send(valid.copy().POST(HttpRequest.BodyPublishers.ofInputStream(
                () -> new ByteArrayInputStream(large)))).statusCode());
        camel.getRouteController().stopRoute("knative-consumer");
        assertEquals(503, send(valid).statusCode());
        assertNull(deliveries.poll(200, MILLISECONDS));
    }

    @Test
    void unquotesThenDecodesOnceAndChecksLogicalIdentities() {
        var headers = new HashMap<>(Map.of(
                "content-type", List.of("application/json"), "ce-specversion", List.of("1.0"),
                "ce-source", List.of("urn:reviews:orders%2520team"), "ce-type", List.of("\"review%20\\\"done\\\"\""),
                "ce-id", List.of("p%2541"), "X-CHTH-IAC-EVENT-ID", List.of("p%41"),
                "ce-cid", List.of("a+b%20%2542"), CORRELATION_ID, List.of("a+b %42")));
        byte[] data = "null".getBytes(UTF_8);
        Publication event = BinaryCloudEvents.decode(headers, data);
        assertEquals("review \"done\"", event.type());
        assertEquals("p%41", event.id());
        assertEquals("a+b %42", event.correlationId());
        assertTrue(event.data().isNull());
        headers.put("CE-ID", List.of("p%2541"));
        assertThrows(IllegalArgumentException.class, () -> BinaryCloudEvents.decode(headers, data));
        headers.remove("CE-ID");
        headers.remove("ce-cid");
        assertEquals("a+b %42", BinaryCloudEvents.decode(headers, data).correlationId());
        headers.remove(CORRELATION_ID);
        assertFalse(BinaryCloudEvents.decode(headers, data).correlationId().isBlank());
        for (String bad : List.of("%", "a%0", "a%QQ", "a%0A", "%2C", "%C3", "\"a\\\"", "\"a", "a\"", "a\"b")) {
            headers.put("ce-type", List.of(bad));
            assertThrows(IllegalArgumentException.class, () -> BinaryCloudEvents.decode(headers, data));
        }
        headers.remove("ce-type");
        assertThrows(IllegalArgumentException.class, () -> BinaryCloudEvents.decode(headers, data));
    }

    @Test
    void disabledReceiverAllowsProducer() throws Exception {
        var posts = new LinkedBlockingQueue<String>();
        var target = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        target.createContext("/", exchange -> {
            try (exchange) {
                posts.add(exchange.getRequestHeaders().getFirst("ce-id"));
                exchange.sendResponseHeaders(202, -1);
            }
        });
        target.start();
        try {
            start("--chthonios.service.knative.connections.local.url=http://127.0.0.1:" + target.getAddress().getPort());
            assertTrue(server.getBeansOfType(KnativeApi.class).isEmpty());
            assertNull(camel.getRoute("knative-consumer"));
            assertEquals(404, send(request().header("Authorization", CREDENTIAL)).statusCode());
            server.getBean(Knative.class).send("local", new Publication(SOURCE, "p1", "review", "c1", Map.of(),
                    JsonMapper.builder().build().readTree(BODY)));
            assertEquals("p1", posts.poll(5, SECONDS));
            camel.getRouteController().stopRoute("knative-producer");
            assertEquals(0, server.getBean(KnativeProducerRoutes.class).failureCount());
            assertTrue(deliveries.isEmpty());
        } finally {
            target.stop(0);
        }
    }

    @Test
    void verifiesExactGrantPairsAndRestrictsTopic() {
        var grants = List.of(new KnativeProperties.Grant(SOURCE, CREDENTIAL),
                new KnativeProperties.Grant("urn:other", "Bearer other"));
        var settings = new KnativeProperties(Map.of(), new KnativeProperties.Receiver(
                true, "/events", 64, KnativeProperties.SHARED_TOPIC, grants));
        var ingress = new KnativeIngress(settings);
        assertFalse(settings.toString().contains(CREDENTIAL));
        assertTrue(ingress.verify(CREDENTIAL, SOURCE));
        assertFalse(ingress.verify(CREDENTIAL, "urn:other"));
        assertFalse(ingress.verify(null, SOURCE));
        assertThrows(IllegalArgumentException.class,
                () -> new KnativeProperties.Receiver(true, "/events", 64, "https://example.org", grants));
        assertThrows(IllegalArgumentException.class,
                () -> new KnativeProperties.Receiver(true, "/**", 64, KnativeProperties.LOCAL_TOPIC, grants));
    }
}
