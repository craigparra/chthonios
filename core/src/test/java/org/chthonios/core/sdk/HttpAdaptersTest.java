package org.chthonios.core.sdk;

import com.sun.net.httpserver.HttpServer;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.http.base.HttpOperationFailedException;
import org.apache.camel.impl.DefaultCamelContext;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.model.HttpRequestContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.chthonios.core.bus.Headers.*;
import static org.junit.jupiter.api.Assertions.*;

class HttpAdaptersTest {
    private record Wire(String uri, Object body, Object name, Object operation, Object correlation) {}
    private final List<Wire> calls = new ArrayList<>();
    private final DefaultCamelContext camel = new DefaultCamelContext();
    private final JsonMapper json = JsonMapper.builder().build();
    private final HttpRequestContext request = new HttpRequestContext(Map.of(), Map.of(), "POST", "/p", "{}");
    private HttpAdapters adapters;
    private String reply = "{\"status\":200}";

    @BeforeEach
    void start() throws Exception {
        var env = new MockEnvironment();
        env.setActiveProfiles("standalone");
        var addresses = new HttpAddresses(env);
        var endpoints = addresses.client("gitlab");
        camel.addRoutes(new RouteBuilder() {
            public void configure() {
                for (String uri : List.of(endpoints.single(), endpoints.batch())) {
                    from(uri).process(exchange -> {
                        var message = exchange.getMessage();
                        calls.add(new Wire(uri, message.getBody(), message.getHeader("x-chth-http-adapter"),
                                message.getHeader(endpoints.operationHeader()), message.getHeader(CORRELATION_ID)));
                        message.setBody(reply);
                    });
                }
            }
        });
        camel.start();
        adapters = new HttpAdapters(addresses);
        adapters.setObjectMapper(json);
        adapters.setProducer(camel.createProducerTemplate());
        ThreadLocalState.putCorrelationId("fixed");
    }

    @AfterEach
    void stop() throws Exception {
        ThreadLocalState.clear();
        camel.close();
    }

    @Test
    void unavailableAdapterPeerDoesNotReplayDelivery() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var calls = new AtomicInteger();
        server.createContext("/http/exchange/http", exchange -> {
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                if ("POST".equals(exchange.getRequestMethod())) calls.incrementAndGet();
                exchange.sendResponseHeaders(503, -1);
            }
        });
        server.start();
        try {
            var env = new MockEnvironment().withProperty("chthonios.service.http.url",
                    "http://127.0.0.1:" + server.getAddress().getPort());
            env.setActiveProfiles("http");
            var keys = new ClusterPassphrases(env);
            camel.getRegistry().bind("httpAdapterClusterPassphrases", keys.mailClusterPassphrases());
            var sdk = new HttpAdapters(new HttpAddresses(env));
            sdk.setObjectMapper(json);
            sdk.setProducer(camel.createProducerTemplate());
            var failure = assertThrows(HttpOperationFailedException.class,
                    () -> sdk.request("slack", request, "delivery-1"));
            assertEquals(503, failure.getStatusCode());
            assertEquals(1, calls.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void noLookup() {
        assertNotNull(adapters.get("unregistered"));
        int callsAfterGet = calls.size();
        assertEquals(0, callsAfterGet);
    }

    @Test
    void namedAndOneOff() throws Exception {
        var named = adapters.get("gitlab");
        assertEquals(200, named.request(request).getBody().status());
        adapters.request("gitlab", request);
        var namedWire = calls.get(0);
        var convenienceWire = calls.get(1);
        assertEquals(namedWire, convenienceWire);
        assertEquals(new Wire("direct:PRIVILEGED.QUEUE.ADAPTER.GITLAB.REQ.V1", json.writeValueAsString(request),
                "gitlab", HTTP_OPERATION_BASIC_REQUEST, "fixed"), namedWire);
        reply = "[{\"status\":201},{\"status\":404}]";
        var batch = List.of(request, request.withText("two"));
        assertEquals(404, named.parallelRequest(batch).getBody().getLast().status());
        adapters.parallelRequest("gitlab", batch);
        named.parallelRequest(request, List.of("{}", "two"));
        adapters.parallelRequest("gitlab", request, List.of("{}", "two"));
        for (Wire call : calls.subList(2, 6)) {
            assertEquals(new Wire(namedWire.uri() + ".BATCH", json.writeValueAsString(batch),
                    "gitlab", HTTP_OPERATION_PARALLEL_REQUEST, "fixed"), call);
        }
    }

    @Test
    void explicitCorrelationOverridesWorkerStateOnlyOnTheInternalExchange() throws Exception {
        var named = adapters.get("gitlab");
        adapters.request("gitlab", request, "request-1");
        named.request(request, "request-2");
        named.request(request);
        assertEquals(List.of("request-1", "request-2", "fixed"), calls.stream().map(Wire::correlation).toList());
        for (Wire call : calls) assertEquals(json.writeValueAsString(request), call.body());
    }

    @Test
    void rejectsInvalidExplicitCorrelationBeforeDispatch() {
        for (String invalid : new String[]{null, "", " ", "a\rb", "a\u007fb"}) {
            assertThrows(IllegalArgumentException.class, () -> adapters.request("gitlab", request, invalid));
        }
        assertTrue(calls.isEmpty());
    }

    @Test
    void rejectsMalformedReplies() {
        for (String invalid : List.of("null", "{", "[]", "{}")) {
            reply = invalid;
            assertThrows(IllegalStateException.class, () -> adapters.request("gitlab", request));
        }
        for (String invalid : List.of("null", "[", "[]", "[null]", "[{}]", "{\"status\":200}")) {
            reply = invalid;
            assertThrows(IllegalStateException.class, () -> adapters.parallelRequest("gitlab", List.of(request)));
        }
    }
}
