package org.chthonios.http;

import io.micrometer.core.instrument.MeterRegistry;
import org.apache.activemq.artemis.api.core.RoutingType;
import org.apache.activemq.artemis.core.server.embedded.EmbeddedActiveMQ;
import org.apache.camel.CamelContext;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.component.jms.JmsEndpoint;
import org.chthonios.core.lang.RemoteException;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.model.HttpRequestContext;
import org.chthonios.core.sdk.HttpAdapters;
import org.chthonios.core.sdk.HttpAddresses;
import org.chthonios.http.bus.BackendFixture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.ApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.concurrent.TimeUnit.NANOSECONDS;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.http.HttpApplicationTest.start;
import static org.chthonios.http.bus.BackendFixture.*;
import static org.junit.jupiter.api.Assertions.*;

class HttpBrokerTest {
    @TempDir Path home;

    @AfterEach void clear() { ThreadLocalState.clear(); }

    private static HttpRequestContext post(String path) {
        return new HttpRequestContext(null, null, "POST", path, null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"amq", "amq-exclusive-reply-to"})
    void temporaryAndExclusiveReplies(String profile) throws Exception {
        try (var backend = new BackendFixture(); var context = start(profile, backend, home);
             var callers = Executors.newVirtualThreadPerTaskExecutor()) {
            var sdk = context.getBean(HttpAdapters.class);
            var single = new Gate();
            var batch = new Gate();
            backend.respond(exchange -> {
                boolean one = exchange.getRequestURI().getPath().equals("/single");
                (one ? single : batch).hold();
                json(exchange, one ? 201 : 503, "null");
            });
            var one = callers.submit(() -> sdk.request("one", post("/single")));
            var many = callers.submit(() -> sdk.get("one").parallelRequest(List.of(post("/batch"), post("/../bad"))));
            try {
                assertTrue(single.entered() && batch.entered());
                var broker = context.getBean(EmbeddedActiveMQ.class).getActiveMQServer();
                if (profile.equals("amq")) {
                    int temporary = 0;
                    for (String name : broker.getActiveMQServerControl().getQueueNames()) {
                        var queue = broker.locateQueue(name);
                        if (queue.isTemporary() && queue.getRoutingType() == RoutingType.ANYCAST
                                && queue.getConsumerCount() > 0) temporary++;
                    }
                    assertEquals(2, temporary);
                } else {
                    for (String suffix : List.of(".node.1", ".BATCH.node.1")) {
                        var queue = broker.locateQueue("PRIVILEGED.QUEUE.ADAPTER.ONE.REP.V1" + suffix);
                        assertEquals(1, queue.getConsumerCount());
                    }
                }
                batch.release();
                var results = many.get(5, SECONDS).getBody();
                assertEquals(503, results.getFirst().status());
                assertTrue(results.getFirst().body().isNull());
                assertEquals("INVALID_REQUEST", results.getLast().failure().code());
                assertFalse(one.isDone());
            } finally {
                single.release();
                batch.release();
            }
            assertEquals(201, one.get(5, SECONDS).getBody().status());
            assertEquals(2, backend.count());
            var endpoints = context.getBean(HttpAddresses.class).client("one");
            var camel = context.getBean(CamelContext.class);
            long singleWait = camel.getEndpoint(endpoints.single(), JmsEndpoint.class).getRequestTimeout();
            long batchWait = camel.getEndpoint(endpoints.batch(), JmsEndpoint.class).getRequestTimeout();
            assertTrue(singleWait > 15_000);
            assertTrue(batchWait >= 13 * 10_000 + 5_000 && batchWait > singleWait, "JMS batch wait " + batchWait);
        }
    }

    @Test void wireParity() throws Exception {
        try (var backend = new BackendFixture(); var http = start("http", backend, home.resolve("http"));
             var broker = start("amq", backend, home.resolve("broker"))) {
            backend.respond(exchange -> {
                // Exclude the fixture's wall clock so the messages can be compared in full.
                exchange.getResponseHeaders().set("Connection", "Date");
                exchange.getResponseHeaders().add("X-Note", "first");
                exchange.getResponseHeaders().add("X-Note", "second");
                switch (exchange.getRequestURI().getPath()) {
                    case "/absent" -> exchange.sendResponseHeaders(204, -1);
                    case "/empty" -> reply(exchange, 200, "text/plain", new byte[0]);
                    case "/binary" -> reply(exchange, 200, "application/octet-stream", new byte[]{-1});
                    case "/null" -> json(exchange, 200, "null");
                    default -> json(exchange, 400, "\"{}\"");
                }
            });
            var directJson = raw(http, "direct:PRIVILEGED.QUEUE.ADAPTER.ONE.REQ.V1.BATCH");
            var brokerJson = raw(broker, broker.getBean(HttpAddresses.class).client("one").batch());
            assertEquals(directJson, brokerJson);
            assertEquals(directJson, raw(http, http.getBean(HttpAddresses.class).client("one").batch()));
            assertEquals(6, directJson.size());
            assertFalse(directJson.get(0).has("body"));
            assertEquals("", directJson.get(1).get("body").stringValue());
            assertEquals("/w==", directJson.get(2).get("body").stringValue());
            assertTrue(directJson.get(3).get("body").isNull());
            assertEquals("{}", directJson.get(4).get("body").stringValue());
            assertEquals(400, directJson.get(4).get("status").intValue());
            assertEquals("INVALID_REQUEST", directJson.get(5).get("failure").get("code").stringValue());
            assertEquals(15, backend.count());
            for (int i = 0; i < backend.count(); i++) {
                var request = backend.request(i);
                String expected = switch (request.uri().getPath()) {
                    case "/null" -> "null";
                    case "/scalar" -> "\"{}\"";
                    default -> "";
                };
                assertEquals(expected, new String(request.body(), UTF_8));
            }
        }
    }

    private JsonNode raw(ApplicationContext context, String uri) {
        var response = context.getBean(ProducerTemplate.class).request(uri, exchange -> {
            var message = exchange.getMessage();
            message.setHeader(CORRELATION_ID, "parity");
            message.setHeader(HTTP_ADAPTER, "one");
            message.setHeader("x-chth-adapter-one-operation", "parallelRequest");
            message.setBody("""
                    [{"path":"/absent"},{"path":"/empty"},{"path":"/binary"},
                     {"path":"/null","method":"POST","encoding":"json","body":null},
                     {"path":"/scalar","method":"POST","encoding":"json","body":"{}"},null]
                    """);
        });
        assertNull(response.getException());
        assertEquals("parity", response.getMessage().getHeader(CORRELATION_ID));
        return context.getBean(ObjectMapper.class).readTree(response.getMessage().getBody(String.class));
    }

    @Test void fullBatchAcrossSlowWaves() throws Exception {
        try (var backend = new BackendFixture(); var context = start("amq", backend, home)) {
            var sdk = context.getBean(HttpAdapters.class);
            var active = new AtomicInteger();
            var peak = new AtomicInteger();
            var hits = IntStream.range(0, 100).mapToObj(i -> new AtomicInteger()).toList();
            backend.respond(exchange -> {
                int i = Integer.parseInt(exchange.getRequestURI().getPath().substring(1));
                hits.get(i).incrementAndGet();
                peak.accumulateAndGet(active.incrementAndGet(), Math::max);
                Thread.sleep(100);
                active.decrementAndGet();
                json(exchange, 201, Integer.toString(i));
            });
            var items = IntStream.range(0, 100).mapToObj(i -> post("/" + i)).toList();
            long start = System.nanoTime();
            var fullBatch = sdk.parallelRequest("one", items);
            long elapsed = NANOSECONDS.toMillis(System.nanoTime() - start);
            System.out.printf("100-item JMS batch in %d ms, peak %d, writes %d%n", elapsed, peak.get(), backend.count());
            assertEquals(100, fullBatch.getBody().size());
            assertTrue(peak.get() > 1 && peak.get() <= 8);
            assertEquals(100, backend.count());
            for (var hitCountPerWrite : hits) assertEquals(1, hitCountPerWrite.get());
            for (int i = 0; i < 100; i++) assertEquals(i, fullBatch.getBody().get(i).body().intValue());
            var timer = context.getBean(MeterRegistry.class).get("chthonios.http.requests")
                    .tags("adapter", "one", "outcome", "2xx").timer();
            assertEquals(100, timer.count());
            assertTrue(timer.totalTime(SECONDS) >= 10);
        }
    }

    @Test void expiredItemsDoNotStartMoreWrites() throws Exception {
        try (var backend = new BackendFixture(); var context = start("amq", backend, home,
                "chthonios.adapter.http.adapters.one.max-concurrency=1",
                "chthonios.adapter.http.adapters.one.capacity-timeout=200ms",
                "chthonios.adapter.http.adapters.one.response-timeout=500ms")) {
            var gate = new Gate();
            backend.respond(exchange -> gate.hold());
            var sdk = context.getBean(HttpAdapters.class);
            long start = System.nanoTime();
            try {
                var results = sdk.parallelRequest("one", Collections.nCopies(4, post("/write"))).getBody();
                long elapsed = NANOSECONDS.toMillis(System.nanoTime() - start);
                System.out.printf("JMS timeout and queued capacity failures in %d ms%n", elapsed);
                assertTrue(elapsed >= 500 && elapsed < 5000);
                assertEquals("TIMEOUT", results.getFirst().failure().code());
                for (int i = 1; i < 4; i++) assertEquals("CAPACITY", results.get(i).failure().code());
                assertEquals(1, backend.count());
            } finally {
                gate.release();
            }
        }
    }

    @Test void encodedBudgets() throws Exception {
        try (var backend = new BackendFixture(); var context = start("amq", backend, home)) {
            var sdk = context.getBean(HttpAdapters.class);
            var bytes = new byte[1_048_576 - 1024];
            backend.respond(exchange -> reply(exchange, 200, "application/octet-stream", bytes));
            var item = post("/write").withBytes(bytes);
            var six = Collections.nCopies(6, item);
            var json = context.getBean(ObjectMapper.class);
            long start = System.nanoTime();
            var result = sdk.parallelRequest("one", six).getBody();
            long elapsed = NANOSECONDS.toMillis(System.nanoTime() - start);
            int requestBytes = json.writeValueAsBytes(six).length;
            int replyBytes = json.writeValueAsBytes(result).length;
            System.out.printf("JMS Base64 request %d bytes, reply %d bytes in %d ms%n", requestBytes, replyBytes, elapsed);
            assertTrue(requestBytes > 8_370_000 && replyBytes > 8_370_000);
            assertEquals(6, result.size());
            for (var outcome : result) assertEquals(item.body(), outcome.body());
            assertThrows(RemoteException.class, () -> sdk.parallelRequest("one", Collections.nCopies(7, item)));
            assertThrows(RemoteException.class, () -> sdk.parallelRequest("one", Collections.nCopies(101, post("/write"))));
            assertEquals("SIZE", sdk.request("one", post("/write").withBytes(new byte[1_048_577]))
                    .getBody().failure().code());
            assertEquals(6, backend.count());
            assertThrows(RemoteException.class, () -> sdk.parallelRequest("one", Collections.nCopies(7, post("/write"))));
            assertEquals(13, backend.count());
        }
    }
}
