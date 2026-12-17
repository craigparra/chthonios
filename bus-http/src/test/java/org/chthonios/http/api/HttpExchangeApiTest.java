package org.chthonios.http.api;

import org.apache.camel.impl.DefaultCamelContext;
import org.chthonios.core.conf.jackson.JacksonConf;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.model.HttpRequestContext;
import org.chthonios.core.sdk.ClusterPassphrases;
import org.chthonios.core.sdk.HttpAdapters;
import org.chthonios.core.sdk.HttpAddresses;
import org.chthonios.http.Application;
import org.chthonios.http.bus.BackendFixture;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.http.bus.BackendFixture.json;
import static org.junit.jupiter.api.Assertions.*;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class HttpExchangeApiTest {
    private static final String PATH = "/http/exchange/http";
    private static final String OP = "x-chth-custom-operation";
    private static final String BASIC = "basicRequest";
    private static final String REQUEST = "{\"path\":\"/ok\"}";
    private static final String PREFIX = "chthonios.adapter.http.adapters.one.";
    private final HttpClient peer = HttpClient.newHttpClient();
    private BackendFixture backend;
    private ConfigurableApplicationContext server;

    @BeforeAll void start() throws Exception {
        backend = new BackendFixture();
        server = start("http", true);
    }

    private ConfigurableApplicationContext start(String profile, boolean declared) {
        var app = new SpringApplicationBuilder(Application.class);
        if (declared) app.properties(PREFIX + "base-url=" + backend.origin(),
                PREFIX + "service-name=custom", PREFIX + "max-message-bytes=1024");
        return app.run("--server.address=127.0.0.1", "--server.port=0", "--spring.profiles.active=" + profile,
                "--chthonios.cluster.passphrase=active,previous", "--spring.main.banner-mode=off",
                "--chthonios.service.versions.topic.uri=direct:testVersionsTopic",
                "--chthonios.service.health.queue.uri=direct:testHealth",
                "--chthonios.service.versions.queue.uri=direct:testVersions",
                "--springdoc.api-docs.enabled=false", "--springdoc.swagger-ui.enabled=false");
    }

    @AfterAll void stop() {
        if (server != null) server.close();
        backend.close();
        peer.close();
    }

    private String base(ConfigurableApplicationContext context) {
        return "http://127.0.0.1:" + context.getEnvironment().getRequiredProperty("local.server.port");
    }

    private HttpResponse<String> post(ConfigurableApplicationContext context, HttpRequest.BodyPublisher body,
                                      String... headers) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(base(context) + PATH)).timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json").headers(headers).POST(body).build();
        return peer.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(String... headers) throws Exception {
        return post(server, HttpRequest.BodyPublishers.ofString(REQUEST), headers);
    }

    @Test void multipleCredentialsAndSelectors() throws Exception {
        var hitsBeforeValidDispatch = new AtomicInteger();
        backend.respond(exchange -> {
            hitsBeforeValidDispatch.incrementAndGet();
            json(exchange, 200, "{}");
        });
        var duplicateCredential = post(CLUSTER_PASSPHRASE, "active", "X-Chth-Cluster-Passphrase", "active",
                HTTP_ADAPTER, "one", OP, BASIC);
        assertEquals(401, duplicateCredential.statusCode());
        assertEquals(401, post(CLUSTER_PASSPHRASE, "wrong", HTTP_ADAPTER, "unknown").statusCode());
        assertEquals(401, post(HTTP_ADAPTER, "one", OP, BASIC).statusCode());
        var conflictingSelectors = post(CLUSTER_PASSPHRASE, "active", HTTP_ADAPTER, "one", OP, BASIC,
                "x-chth-adapter-other-operation", BASIC);
        assertEquals(400, conflictingSelectors.statusCode());
        for (var invalid : List.of(
                post(CLUSTER_PASSPHRASE, "active", HTTP_ADAPTER, "one"),
                post(CLUSTER_PASSPHRASE, "active", OP, BASIC),
                post(CLUSTER_PASSPHRASE, "active", HTTP_ADAPTER, "unknown", OP, BASIC),
                post(CLUSTER_PASSPHRASE, "active", HTTP_ADAPTER, "one", "X-Chth-Http-Adapter", "one", OP, BASIC),
                post(CLUSTER_PASSPHRASE, "active", HTTP_ADAPTER, "one", OP, BASIC, OP, BASIC),
                post(CLUSTER_PASSPHRASE, "active", HTTP_ADAPTER, "one", OP, BASIC, OP, "parallelRequest"),
                post(CLUSTER_PASSPHRASE, "active", HTTP_ADAPTER, "one", "x-chth-adapter-one-operation", BASIC),
                post(CLUSTER_PASSPHRASE, "active", HTTP_ADAPTER, "one", OP, "unknown"))) {
            assertEquals(400, invalid.statusCode());
            assertTrue(invalid.body().isEmpty());
        }
        assertEquals(0, hitsBeforeValidDispatch.get());
        assertEquals(200, post(CLUSTER_PASSPHRASE, "active", HTTP_ADAPTER, "one", OP, BASIC).statusCode());
        assertEquals(1, hitsBeforeValidDispatch.get());
    }

    @Test void rotation() throws Exception {
        backend.respond(exchange -> json(exchange, 200, "null"));
        for (String key : List.of("active", "previous")) {
            var response = post(CLUSTER_PASSPHRASE, key, HTTP_ADAPTER, "one", OP, BASIC,
                    CORRELATION_ID, "round-trip", IAM_AUTH_SUBJECT, "untrusted", IAM_TOKEN, "untrusted");
            assertEquals(200, response.statusCode());
            assertEquals("round-trip", response.headers().firstValue(CORRELATION_ID).orElseThrow());
            assertTrue(response.headers().firstValue(CLUSTER_PASSPHRASE).isEmpty());
            assertTrue(response.headers().firstValue(IAM_AUTH_SUBJECT).isEmpty());
            assertTrue(response.headers().firstValue(IAM_TOKEN).isEmpty());
            assertTrue(new JacksonConf().objectMapper().readTree(response.body()).get("body").isNull());
        }
        assertEquals(401, post(CLUSTER_PASSPHRASE, "retired", HTTP_ADAPTER, "one", OP, BASIC).statusCode());
    }

    @Test void rawSingleAndBatch() throws Exception {
        int before = backend.count();
        backend.respond(exchange -> json(exchange, 200, "null"));
        var env = new MockEnvironment().withProperty("chthonios.service.http.url", base(server))
                .withProperty("chthonios.adapter.http.clients.one.service-name", "custom")
                .withProperty("chthonios.cluster.passphrase", "active");
        env.setActiveProfiles("http");
        try (var camel = new DefaultCamelContext()) {
            camel.getRegistry().bind("httpAdapterClusterPassphrases", new ClusterPassphrases(env).mailClusterPassphrases());
            camel.start();
            var mapper = new JacksonConf().objectMapper();
            var sdk = new HttpAdapters(new HttpAddresses(env));
            sdk.setObjectMapper(mapper);
            sdk.setProducer(camel.createProducerTemplate());
            ThreadLocalState.putCorrelationId("sdk-trip");
            var item = new HttpRequestContext(null, null, "POST", "/echo", null);
            var nil = item.withJson(mapper.nullNode());
            var single = sdk.request("one", nil);
            assertTrue(single.getBody().body().isNull());
            assertEquals("sdk-trip", single.getHeaders().get(CORRELATION_ID));
            assertEquals("null", new String(backend.request(before).body(), UTF_8));
            var backendHeaders = backend.request(before).headers();
            assertNull(backendHeaders.get(CLUSTER_PASSPHRASE));
            assertNull(backendHeaders.get(HTTP_ADAPTER));
            assertNull(backendHeaders.get(OP));
            backend.respond(exchange -> json(exchange, 200, exchange.getRequestURI().getPath().equals("/echo")
                    ? "null" : "\"{\\\"a\\\":1} ø\""));
            var text = new HttpRequestContext(null, null, "POST", "/text", "Δ ø");
            var batch = sdk.get("one").parallelRequest(List.of(text, nil));
            assertEquals("sdk-trip", batch.getHeaders().get(CORRELATION_ID));
            assertEquals("{\"a\":1} ø", batch.getBody().getFirst().body().stringValue());
            assertTrue(batch.getBody().getLast().body().isNull());
        } finally {
            ThreadLocalState.clear();
        }
        assertEquals(before + 3, backend.count());
        var text = backend.request(before + 1).uri().getPath().equals("/text") ? before + 1 : before + 2;
        assertEquals("Δ ø", new String(backend.request(text).body(), UTF_8));
    }

    @Test void boundsRawBodyBeforeDispatch() throws Exception {
        int before = backend.count();
        byte[] large = (REQUEST + " ".repeat(1024)).getBytes(UTF_8);
        assertEquals(413, post(server, HttpRequest.BodyPublishers.ofByteArray(large),
                CLUSTER_PASSPHRASE, "active", HTTP_ADAPTER, "one", OP, BASIC).statusCode());
        var chunked = HttpRequest.BodyPublishers.ofByteArrays(List.of(large));
        assertEquals(413, post(server, chunked, CLUSTER_PASSPHRASE, "active", HTTP_ADAPTER, "one", OP, BASIC).statusCode());
        byte[] malformed = REQUEST.getBytes(UTF_8);
        malformed[malformed.length - 3] = (byte) 0xff;
        assertEquals(400, post(server, HttpRequest.BodyPublishers.ofByteArray(malformed),
                CLUSTER_PASSPHRASE, "active", HTTP_ADAPTER, "one", OP, BASIC).statusCode());
        assertEquals(before, backend.count());
    }

    @Test void clearsCallerStateOnEveryExit() {
        var api = server.getBean(HttpExchangeApi.class);
        var request = new MockHttpServletRequest();
        request.setContent(REQUEST.getBytes(UTF_8));
        backend.respond(exchange -> json(exchange, 200, "null"));
        for (int expected : List.of(401, 400, 200)) {
            if (expected == 400) request.addHeader(CLUSTER_PASSPHRASE, "active");
            if (expected == 200) {
                request.addHeader(HTTP_ADAPTER, "one");
                request.addHeader(OP, BASIC);
            }
            var response = new MockHttpServletResponse();
            ThreadLocalState.putCorrelationId("stale");
            try {
                api.post(request, response);
                assertEquals(expected, response.getStatus());
                assertFalse(ThreadLocalState.hasCorrelationId());
            } finally {
                ThreadLocalState.clear();
            }
        }
    }

    @Test void inertRelay() throws Exception {
        for (String profile : List.of("http", "standalone")) {
            try (var inactive = start(profile, profile.equals("standalone"))) {
                var mapping = inactive.getBean("requestMappingHandlerMapping", RequestMappingHandlerMapping.class);
                assertTrue(mapping.getHandlerMethods().keySet().stream()
                        .noneMatch(info -> info.getPatternValues().contains(PATH)));
                var disabledRelay = post(inactive, HttpRequest.BodyPublishers.ofString(REQUEST),
                        CLUSTER_PASSPHRASE, "active", HTTP_ADAPTER, "one", OP, BASIC);
                assertEquals(404, disabledRelay.statusCode());
            }
        }
    }
}
