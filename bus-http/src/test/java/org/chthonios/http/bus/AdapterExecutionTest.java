package org.chthonios.http.bus;

import org.apache.camel.Exchange;
import org.apache.camel.ExchangePropertyKey;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.impl.DefaultCamelContext;
import org.apache.camel.support.DefaultExchange;
import org.chthonios.core.model.HttpRequestContext;
import org.chthonios.core.model.HttpResponseContext;
import org.chthonios.core.sdk.HttpAddresses;
import org.chthonios.http.conf.AdapterCatalog;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.chthonios.http.bus.BackendFixture.*;
import static org.junit.jupiter.api.Assertions.*;

class AdapterExecutionTest {
    private final BackendFixture server = new BackendFixture();
    private final DefaultCamelContext camel = new DefaultCamelContext();
    private final OrderedResults results = new OrderedResults();

    AdapterExecutionTest() throws IOException {}

    @AfterEach void close() throws Exception {
        camel.close();
        server.close();
    }

    private AdapterExecution adapter(String name, int concurrency, int batch, String timeout) {
        String prefix = "chthonios.adapter.http.adapters." + name + ".";
        var env = new MockEnvironment()
                .withProperty(prefix + "base-url", server.origin())
                .withProperty(prefix + "max-concurrency", Integer.toString(concurrency))
                .withProperty(prefix + "max-batch-size", Integer.toString(batch))
                .withProperty(prefix + "capacity-timeout", timeout);
        var definition = new AdapterCatalog(env, new HttpAddresses(env)).require(name);
        return new AdapterExecution(definition, new BackendHttp());
    }

    private HttpRequestContext post(String path) {
        return new HttpRequestContext(null, null, "POST", path, "{}");
    }

    @Test void raceTwoBatchesAndSingle() throws Exception {
        var gates = IntStream.range(0, 8).mapToObj(i -> new Gate()).toList();
        var active = new AtomicInteger();
        var peak = new AtomicInteger();
        server.respond(exchange -> {
            int i = Integer.parseInt(exchange.getRequestURI().getPath().substring(1));
            peak.accumulateAndGet(active.incrementAndGet(), Math::max);
            gates.get(i).hold();
            active.decrementAndGet();
            json(exchange, 210 + i, "{}");
        });
        try (var execution = adapter("gitlab", 8, 4, "1s");
             var callers = Executors.newVirtualThreadPerTaskExecutor()) {
            camel.addRoutes(new RouteBuilder() {
                @Override public void configure() {
                    from("direct:batch")
                            .split(body(), results).parallelProcessing().synchronous()
                                .executorService(execution.executor())
                                .process(e -> e.getMessage().setBody(
                                        execution.execute(e.getMessage().getBody(HttpRequestContext.class))))
                            .end()
                            .process(e -> e.getMessage().setBody(results.finish(e).stream()
                                    .map(HttpResponseContext::status).toList()));
                }
            });
            camel.start();
            try (var producer = camel.createProducerTemplate()) {
                var first = callers.submit(() -> producer.requestBody("direct:batch",
                        List.of(post("/0"), post("/1"), post("/2"), post("/3"))));
                var second = callers.submit(() -> producer.requestBody("direct:batch",
                        List.of(post("/4"), post("/5"), post("/6"), post("/7"))));
                try {
                    for (var gate : gates) assertTrue(gate.entered());
                    var saturated = execution.execute(post("/single"));
                    assertEquals("CAPACITY", saturated.failure().code());
                    assertEquals(8, peak.get());
                    gates.subList(4, 8).reversed().forEach(Gate::release);
                    assertEquals(List.of(214, 215, 216, 217), second.get(5, SECONDS));
                    assertFalse(first.isDone());
                } finally {
                    gates.reversed().forEach(Gate::release);
                }
                assertEquals(List.of(210, 211, 212, 213), first.get(5, SECONDS));
                assertEquals(List.of(), producer.requestBody("direct:batch", List.of()));
                assertEquals(8, server.count());
            }
        }
    }

    @Test void saturatedPoolStillCompletesEverySplitIndex() throws Exception {
        var gate = new Gate();
        try (var execution = adapter("gitlab", 1, 2048, "5s")) {
            camel.addRoutes(new RouteBuilder() {
                @Override public void configure() {
                    from("direct:overflow")
                            .split(body(), results).parallelProcessing().synchronous()
                                .executorService(execution.executor())
                                .process(e -> e.getMessage().setBody(execution.execute(null)))
                            .end()
                            .process(e -> e.getMessage().setBody(results.finish(e).stream()
                                    .map(r -> r.failure().code()).toList()));
                }
            });
            camel.start();
            try (var producer = camel.createProducerTemplate()) {
                var pool = execution.executor();
                pool.submit(() -> {
                    gate.hold();
                    return null;
                });
                assertTrue(gate.entered());
                for (int i = 0; i < 2048; i++) pool.submit(() -> {});
                var batch = producer.asyncRequestBody("direct:overflow", Collections.nCopies(2048, "invalid"));
                assertEquals(Collections.nCopies(2048, "INVALID_REQUEST"), batch.get(5, SECONDS));
            } finally {
                gate.release();
            }
        }
    }

    private Exchange item(int index, int size, int status) {
        var exchange = new DefaultExchange(camel);
        exchange.setProperty(ExchangePropertyKey.SPLIT_INDEX, index);
        exchange.setProperty(ExchangePropertyKey.SPLIT_SIZE, size);
        exchange.getMessage().setBody(new HttpResponseContext(status, Map.of(), null, null, null, null));
        return exchange;
    }

    @Test void orderByIndex() {
        Exchange main = results.aggregate(null, item(2, 3, 202));
        Exchange other = results.aggregate(null, item(0, 1, 503));
        main = results.aggregate(main, item(1, 3, 400));
        main = results.aggregate(main, item(0, 3, 201));
        var statusesInInputOrder = results.finish(main).stream().map(HttpResponseContext::status).toList();
        assertEquals(List.of(201, 400, 202), statusesInInputOrder);
        assertEquals(503, results.finish(other).getFirst().status());
    }

    @Test void malformedAggregateFails() {
        var incomplete = results.aggregate(null, item(0, 2, 201));
        assertThrows(IllegalStateException.class, () -> results.finish(incomplete));
        assertThrows(IllegalStateException.class, () -> results.aggregate(incomplete, item(0, 2, 400)));
        assertThrows(IllegalStateException.class, () -> results.aggregate(null, item(2, 2, 400)));
        var missing = item(0, 1, 200);
        missing.removeProperty(ExchangePropertyKey.SPLIT_INDEX);
        assertThrows(IllegalStateException.class, () -> results.aggregate(null, missing));
    }

    @Test void capacityAndRelease() throws Exception {
        var gate = new Gate();
        server.respond(exchange -> {
            gate.hold();
            json(exchange, 201, "{}");
        });
        try (var execution = adapter("gitlab", 1, 1, "250ms")) {
            var pool = execution.executor();
            var active = pool.submit(() -> execution.execute(post("/first")));
            try {
                assertTrue(gate.entered());
                var interrupted = new FutureTask<>(() -> {
                    var result = execution.execute(post("/interrupted"));
                    assertTrue(Thread.currentThread().isInterrupted());
                    return result;
                });
                var thread = Thread.startVirtualThread(interrupted);
                long until = System.nanoTime() + SECONDS.toNanos(1);
                while (thread.getState() != Thread.State.TIMED_WAITING && thread.isAlive()
                        && System.nanoTime() < until) Thread.onSpinWait();
                assertEquals(Thread.State.TIMED_WAITING, thread.getState());
                thread.interrupt();
                assertEquals("CAPACITY", interrupted.get(5, SECONDS).failure().code());

                var queued = pool.submit(() -> execution.execute(post("/queued")));
                assertSame(Thread.currentThread(), pool.submit(Thread::currentThread).get(5, SECONDS));
                // Hold the only worker for at least the admission timeout of the queued item.
                var saturated = execution.execute(post("/single"));
                assertEquals("CAPACITY", saturated.failure().code());
                gate.release();
                assertEquals(201, active.get(5, SECONDS).status());
                assertEquals("CAPACITY", queued.get(5, SECONDS).failure().code());
                assertEquals("INVALID_REQUEST", execution.execute(null).failure().code());
                assertEquals(201, execution.execute(post("/again")).status());
                assertEquals(2, server.count());
            } finally {
                gate.release();
            }
        }
    }

    @Test void independentAdapters() throws Exception {
        var gate = new Gate();
        var full = new CountDownLatch(9);
        var otherAdapterCompleted = new AtomicInteger();
        server.respond(exchange -> {
            if (exchange.getRequestURI().getPath().equals("/free")) {
                otherAdapterCompleted.incrementAndGet();
            } else {
                full.countDown();
                gate.hold();
            }
            json(exchange, 200, "{}");
        });
        try (var one = adapter("gitlab", 1, 4, "1s");
             var eight = adapter("jira", 8, 8, "1s")) {
            var calls = new ArrayList<Future<HttpResponseContext>>();
            try {
                calls.add(one.executor().submit(() -> one.execute(post("/one"))));
                assertTrue(gate.entered());
                assertEquals(200, eight.execute(post("/free")).status());
                assertEquals(1, otherAdapterCompleted.get());
                for (int i = 0; i < 8; i++)
                    calls.add(eight.executor().submit(() -> eight.execute(post("/eight"))));
                assertTrue(full.await(5, SECONDS));
                assertEquals("CAPACITY", one.execute(post("/busy")).failure().code());
                assertEquals("CAPACITY", eight.execute(post("/busy")).failure().code());
            } finally {
                gate.release();
            }
            for (var call : calls) assertEquals(200, call.get(5, SECONDS).status());
            assertEquals(10, server.count());
        }
    }

    @Test void interruptedShutdownDrainsCallerOverflow() throws Exception {
        var worker = new Gate();
        var overflow = new Gate();
        try (var execution = adapter("gitlab", 1, 1, "1s")) {
            var pool = execution.executor();
            try {
                pool.submit(() -> { worker.hold(); return null; });
                assertTrue(worker.entered());
                pool.submit(() -> {});
                var caller = Thread.startVirtualThread(() -> pool.submit(() -> {
                    overflow.hold();
                    return null;
                }));
                assertTrue(overflow.entered());
                var close = new FutureTask<>(() -> {
                    execution.close();
                    return Thread.currentThread().isInterrupted();
                });
                var closing = Thread.startVirtualThread(close);
                worker.release();
                assertTrue(pool.awaitTermination(5, SECONDS));
                closing.interrupt();
                assertThrows(java.util.concurrent.TimeoutException.class,
                        () -> close.get(100, java.util.concurrent.TimeUnit.MILLISECONDS));
                overflow.release();
                assertTrue(close.get(5, SECONDS));
                caller.join(5000);
                assertFalse(caller.isAlive());
            } finally {
                worker.release();
                overflow.release();
            }
        }
    }

    @Test void shutdownAccountsForEverySubmission() throws Exception {
        var outstandingAfterClose = new AtomicInteger(3);
        var gate = new Gate();
        try (var execution = adapter("gitlab", 1, 2, "1s")) {
            var pool = execution.executor();
            var first = pool.submit(() -> {
                gate.hold();
                return outstandingAfterClose.decrementAndGet();
            });
            assertTrue(gate.entered());
            var next = pool.submit(outstandingAfterClose::decrementAndGet);
            var last = pool.submit(outstandingAfterClose::decrementAndGet);
            var closing = Thread.startVirtualThread(execution::close);
            try {
                long until = System.nanoTime() + SECONDS.toNanos(2);
                while (!pool.isShutdown() && closing.isAlive() && System.nanoTime() < until) Thread.onSpinWait();
                assertTrue(pool.isShutdown());
                assertThrows(RejectedExecutionException.class, () -> pool.submit(() -> {}));
                assertEquals("CAPACITY", execution.execute(post("/late")).failure().code());
            } finally {
                gate.release();
            }
            closing.join(5000);
            assertFalse(closing.isAlive());
            assertTrue(first.isDone() && next.isDone() && last.isDone());
            assertEquals(0, outstandingAfterClose.get());
            assertEquals(0, server.count());
        }
    }
}
