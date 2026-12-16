package org.chthonios.http.bus;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.apache.camel.Message;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.Route;
import org.apache.camel.impl.DefaultCamelContext;
import org.chthonios.core.conf.jackson.JacksonConf;
import org.chthonios.core.lang.RemoteException;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.model.HttpEncoding;
import org.chthonios.core.model.HttpFailure;
import org.chthonios.core.model.HttpRequestContext;
import org.chthonios.core.model.HttpResponseContext;
import org.chthonios.core.sdk.HttpAdapters;
import org.chthonios.core.sdk.HttpAddresses;
import org.chthonios.http.conf.AdapterCatalog;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.http.bus.BackendFixture.*;
import static org.junit.jupiter.api.Assertions.*;

class HttpAdapterRoutesTest {
    private static final String SINGLE = "direct:PRIVILEGED.QUEUE.ADAPTER.GITLAB.REQ.V1";
    private static final String BATCH = SINGLE + ".BATCH";
    private static final String OPERATION = "x-chth-adapter-gitlab-operation";
    private static final String REQUEST = "{\"path\":\"/ok\"}";
    private final BackendFixture server = new BackendFixture();
    private final DefaultCamelContext camel = new DefaultCamelContext();
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final JsonMapper json = new JacksonConf().objectMapper();
    private final Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final String correlation = "test-correlation";
    private ProducerTemplate producer;
    private HttpAdapters adapters;
    private HttpDispatch dispatch;

    HttpAdapterRoutesTest() throws IOException {}

    @BeforeEach void start() throws Exception {
        logs.start();
        root.addAppender(logs);
        String prefix = "chthonios.adapter.http.adapters.";
        var env = new MockEnvironment()
                .withProperty(prefix + "gitlab.base-url", server.origin())
                .withProperty(prefix + "gitlab.headers.PRIVATE-TOKEN", "backend-canary")
                .withProperty(prefix + "gitlab.max-concurrency", "2")
                .withProperty(prefix + "gitlab.capacity-timeout", "750ms")
                .withProperty(prefix + "jira.base-url", server.origin())
                .withProperty(prefix + "jira.route-id", "issues")
                .withProperty(prefix + "jira.max-message-bytes", "1024");
        env.setActiveProfiles("standalone");
        var addresses = new HttpAddresses(env);
        var catalog = new AdapterCatalog(env, addresses);
        dispatch = new HttpDispatch(catalog);
        camel.addRoutes(new HttpAdapterRoutes(catalog, new HttpMetrics(registry)));
        camel.start();
        producer = camel.createProducerTemplate();
        adapters = new HttpAdapters(addresses);
        adapters.setObjectMapper(json);
        adapters.setProducer(producer);
        ThreadLocalState.putCorrelationId(correlation);
    }

    @AfterEach void stop() throws Exception {
        try {
            ThreadLocalState.clear();
            camel.close();
            server.close();
            registry.close();
        } finally {
            root.detachAppender(logs);
            logs.stop();
        }
    }

    private Message raw(String uri, String wire, Map<String, ?> headers) {
        var exchange = producer.request(uri, e -> {
            var message = e.getMessage();
            message.setBody(wire);
            message.setHeader(CORRELATION_ID, correlation);
            headers.forEach(message::setHeader);
        });
        assertNull(exchange.getException());
        assertEquals(correlation, exchange.getMessage().getHeader(CORRELATION_ID));
        return exchange.getMessage();
    }

    private HttpRequestContext post(String path) {
        return new HttpRequestContext(null, null, "POST", path, "{}");
    }

    @Test void threeRoutesPerAdapter() throws Exception {
        var routeIds = camel.getRoutes().stream().map(Route::getRouteId).toList();
        assertEquals(6, routeIds.size());
        assertTrue(routeIds.containsAll(List.of("gitlab - Adapter","gitlab - Batch","gitlab - HTTP")));
        assertTrue(routeIds.containsAll(List.of("issues - Adapter", "issues - Batch", "issues - HTTP")));
        var internalEndpoint = camel.getRoute("gitlab - HTTP").getEndpoint().getEndpointUri().replace("://", ":");
        assertEquals("direct:bus-http.gitlab.execute", internalEndpoint);
        assertEquals(SINGLE, dispatch.resolve("gitlab", "basicRequest"));
        assertEquals(BATCH, dispatch.resolve("gitlab", "parallelRequest"));
        assertEquals(List.of(), adapters.parallelRequest("jira",List.of()).getBody());
        assertEquals(0, server.count());
    }

    @Test void noPartialDispatch() {
        var hitsAfterMalformedOr101Items = new AtomicInteger();
        server.respond(e -> {
            hitsAfterMalformedOr101Items.incrementAndGet();
            json(e, 200, "{}");
        });
        for (String bad : List.of(REQUEST, "null", "[" + REQUEST + ",", "[" + REQUEST + "] []",
                "[" + REQUEST + ",{\"body\":{\"key\":1,\"key\":2}}]",
                "[" + String.join(",", Collections.nCopies(101, REQUEST)) + "]")) {
            assertNotNull(raw(BATCH, bad, Map.of()).getHeader(EXCEPTION));
        }
        assertNotNull(raw(SINGLE, "[]", Map.of()).getHeader(EXCEPTION));
        assertNotNull(raw(SINGLE, "{\"path\":\"/first\",\"path\":\"/last\"}", Map.of()).getHeader(EXCEPTION));
        assertThrows(RemoteException.class, () -> adapters.request("jira", post("/ok").withText("€".repeat(400))));
        assertEquals(0, hitsAfterMalformedOr101Items.get());
    }

    @Test void mixedOutcomes() throws Exception {
        var hitsForThreeWithBadMiddle = new AtomicInteger();
        server.respond(e -> {
            hitsForThreeWithBadMiddle.incrementAndGet();
            json(e, e.getRequestURI().getPath().equals("/ok") ? 201 : 503, "null");
        });
        var reply = adapters.parallelRequest("gitlab", List.of(post("/ok"), post("/../bad"), post("/other")));
        assertEquals(correlation, reply.getHeader(CORRELATION_ID));
        var mixed = reply.getBody();
        assertEquals(201, mixed.getFirst().status());
        assertEquals("INVALID_REQUEST", mixed.get(1).failure().code());
        assertEquals(503, mixed.getLast().status());
        assertTrue(mixed.getLast().body().isNull());
        assertEquals(2, hitsForThreeWithBadMiddle.get());

        var wire = raw(BATCH, """
                [{"path":"/ok"}, 3, null, {"path":"/ok","Path":"/other"}, {"path":3},
                 {"path":"/ok","headers":{"Test":1}}, {"path":"/ok","encoding":1},
                 {"path":"/ok","headers":{"X-A":"first","x-a":"second"}}, {"path":"/other"}]
                """, Map.of());
        assertNull(wire.getHeader(EXCEPTION));
        var results = json.readTree(wire.getBody(String.class));
        assertEquals(9, results.size());
        for (int i = 1; i < 8; i++)
            assertEquals("INVALID_REQUEST", results.get(i).get("failure").get("code").stringValue());
        assertEquals(4, server.count());
        var failures = registry.get("chthonios.http.requests")
                .tags("adapter", "gitlab", "outcome", "INVALID_REQUEST").timer();
        assertEquals(8, failures.count());
        assertTrue(failures.totalTime(java.util.concurrent.TimeUnit.NANOSECONDS) > 0);
    }

    @Test void metadataCannotRetarget() {
        for (var headers : List.of(Map.of(HTTP_ADAPTER, "jira"), Map.of(OPERATION, "parallelRequest"),
                Map.of(HTTP_ADAPTER, List.of("gitlab", "gitlab")), Map.of(OPERATION, "basicRequest,basicRequest"),
                Map.of(OPERATION, List.of("basicRequest", "basicRequest")),
                Map.of(OPERATION, "basicRequest", "x-chth-adapter-jira-operation", "basicRequest"))) {
            assertNotNull(raw(SINGLE, REQUEST, headers).getHeader(EXCEPTION));
        }
        assertThrows(IllegalArgumentException.class, () -> dispatch.resolve(SINGLE, "basicRequest"));
        assertThrows(IllegalArgumentException.class, () -> dispatch.resolve("jira", "other"));
        assertEquals(0, server.count());
        var clean = raw(SINGLE, REQUEST, Map.of("CamelHttpUri", "http://invalid",
                "Authorization", "outer-canary", EXCEPTION, "stale", EXCEPTION_TRACE, "stale"));
        assertEquals(Map.of(CORRELATION_ID, correlation), clean.getHeaders());
        assertNull(server.request(0).headers().getFirst("Authorization"));
        assertEquals("backend-canary", server.request(0).headers().getFirst("PRIVATE-TOKEN"));
    }

    @Test void configuredHeaderAllowsInternalTab() {
        var env = new MockEnvironment()
                .withProperty("chthonios.adapter.http.adapters.gitlab.base-url", server.origin())
                .withProperty("chthonios.adapter.http.adapters.gitlab.headers.X-Note", "one\ttwo");
        var definition = new AdapterCatalog(env, new HttpAddresses(env)).require("gitlab");
        assertEquals("one\ttwo", definition.select("/").headers().get("X-Note"));
    }

    @Test void scalarAndHeaderFidelity() {
        server.respond(e -> {
            e.getResponseHeaders().add("X-Detail", "one\ttwo");
            json(e, 200, "\"{}\"");
        });
        String decimal = "1.2345678901234567890123456789";
        var message = raw(SINGLE, """
                {"method":"POST","path":"/ok","headers":{"X-Detail":"left\\tright"},
                 "encoding":"json","body":%s}
                """.formatted(decimal), Map.of());
        var response = json.readValue(message.getBody(String.class), HttpResponseContext.class);
        assertEquals(200, response.status());
        assertEquals("{}", response.body().stringValue());
        assertTrue(response.headers().containsValue(List.of("one\ttwo")));
        // The JDK loopback server replaces each request HTAB with SP during parsing.
        assertEquals("left right", server.request(0).headers().getFirst("X-Detail"));
        assertEquals(decimal, new String(server.request(0).body(), UTF_8));
    }

    @Test void multibyteReplyWithinBudget() throws Exception {
        String body = "😀".repeat(150);
        server.respond(e -> reply(e, 200, "text/plain", body.getBytes(UTF_8)));
        var response = adapters.parallelRequest("jira", List.of(post("/one"))).getBody().getFirst();
        assertEquals(body, response.body().stringValue());
    }

    @Test void boundedAggregate() throws Exception {
        server.respond(e -> reply(e, 200, "application/octet-stream", new byte[330]));
        assertEquals(440, adapters.request("jira", post("/one")).getBody().body().stringValue().length());
        var failure = assertThrows(RemoteException.class,
                () -> adapters.parallelRequest("jira", List.of(post("/one"), post("/two"), post("/three"))));
        assertEquals(correlation, failure.getRemoteCorrelationId());
        assertNull(failure.getRemoteStackTrace());
        assertEquals(4, server.count());
        server.respond(e -> reply(e, 200, "application/octet-stream", new byte[800]));
        assertThrows(RemoteException.class, () -> adapters.request("jira", post("/single")));
        assertEquals(5, server.count());
    }

    @Test void singleAndParallelShareGate() throws Exception {
        var first = new Gate();
        var second = new Gate();
        server.respond(e -> {
            switch (e.getRequestURI().getPath()) {
                case "/first" -> first.hold();
                case "/second" -> second.hold();
            }
            json(e, 200, "{}");
        });
        try (var callers = Executors.newVirtualThreadPerTaskExecutor()) {
            var a = callers.submit(() -> adapters.parallelRequest("gitlab", List.of(post("/first"))));
            var b = callers.submit(() -> adapters.parallelRequest("gitlab", List.of(post("/second"))));
            try {
                assertTrue(first.entered() && second.entered());
                assertEquals("CAPACITY", adapters.request("gitlab", post("/other")).getBody().failure().code());
                assertEquals(200, adapters.request("jira", post("/free")).getBody().status());
                assertEquals(3, server.count());
            } finally {
                first.release();
                second.release();
            }
            assertEquals(200, a.get(5, SECONDS).getBody().getFirst().status());
            assertEquals(200, b.get(5, SECONDS).getBody().getFirst().status());
        }
        var threads = Thread.getAllStackTraces().keySet().stream()
                .filter(t -> t.getName().startsWith("bus-http-gitlab-")).toList();
        assertFalse(threads.isEmpty());
        camel.stop();
        assertTrue(threads.stream().noneMatch(Thread::isAlive));
    }

    @Test void privateRouteRejectsFabricatedOutcomes() {
        var fake = new HttpResponseContext(null, Map.of(), null, null, null, new HttpFailure("canary", "fake"));
        var reply = producer.request("direct:bus-http.gitlab.execute", e -> e.getMessage().setBody(fake));
        assertNotNull(reply.getMessage().getHeader(EXCEPTION));
        assertTrue(registry.getMeters().isEmpty());
        assertEquals(0, server.count());
    }

    @Test void nullAndAbsentRemainDistinct() throws Exception {
        var plain = new HttpRequestContext(null, null, "POST", "/test", null);
        adapters.request("gitlab", plain);
        adapters.request("gitlab", plain.withJson(json.readTree("null")));
        adapters.request("gitlab", plain.withJson(json.readTree("\"{}\"")));
        assertEquals(0, server.request(0).body().length);
        assertEquals("null", new String(server.request(1).body(), UTF_8));
        assertEquals("\"{}\"", new String(server.request(2).body(), UTF_8));
    }

    @Test void chargeBeforeOrderedAggregation() {
        var env = new MockEnvironment()
                .withProperty("chthonios.adapter.http.adapters.jira.base-url", server.origin())
                .withProperty("chthonios.adapter.http.adapters.jira.max-message-bytes", "1024");
        var definition = new AdapterCatalog(env, new HttpAddresses(env)).require("jira");
        var parent = new org.apache.camel.support.DefaultExchange(camel);
        parent.getMessage().setBody("[{},{}]");
        HttpEnvelope.read(parent, definition, true);
        var first = parent.copy();
        var second = parent.copy();
        var result = new HttpResponseContext(200, Map.of(), null, HttpEncoding.TEXT,
                json.getNodeFactory().stringNode("x".repeat(600)), null);
        HttpEnvelope.complete(second, result);
        HttpEnvelope.complete(first, result);
        assertSame(result, second.getMessage().getBody());
        assertNull(first.getMessage().getBody(HttpResponseContext.class).body());
        parent.getMessage().setBody(List.of(first.getMessage().getBody(), second.getMessage().getBody()));
        assertThrows(IllegalArgumentException.class, () -> HttpEnvelope.write(parent, definition, true));
    }

    @Test void safeDiagnostics() throws Exception {
        var message = raw(SINGLE, "{\"path\":\"/payload-canary\",bad", Map.of("Authorization", "outer-canary"));
        assertNotNull(message.getHeader(EXCEPTION));
        assertNull(message.getHeader(EXCEPTION_TRACE));
        var invalid = adapters.request("gitlab", post("http://url-canary")).getBody();
        assertEquals("INVALID_REQUEST", invalid.failure().code());
        adapters.request("gitlab", post("/payload-canary"));
        String diagnostics = message.getHeaders() + message.getBody(String.class) + invalid.failure().message()
                + camel.getRouteDefinitions() + registry.getMeters().stream().map(m -> m.getId()).toList()
                + logs.list.stream().map(event -> event.getFormattedMessage()
                        + (event.getThrowableProxy() == null ? "" : ThrowableProxyUtil.asString(event.getThrowableProxy())))
                        .toList();
        assertFalse(diagnostics.contains("canary"));
    }
}
