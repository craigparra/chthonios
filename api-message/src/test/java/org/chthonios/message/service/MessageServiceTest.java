package org.chthonios.message.service;

import org.chthonios.core.model.message.DeliveryReport;
import org.chthonios.core.model.message.DeliveryResult;
import org.chthonios.core.model.message.MessageRequest;
import org.chthonios.message.conf.MessageCatalog;
import org.chthonios.message.conf.MessageSettings;
import org.chthonios.message.resolve.MessageResolver;
import org.chthonios.message.spi.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.*;

@Timeout(10)
class MessageServiceTest {
    private static final MessageRequest REQUEST = new MessageRequest(Map.of());
    private static final DeliveryOutcome ACCEPTED = new DeliveryOutcome("accepted", "ref-123", null);
    private static final MessageSettings.Transport ROUTE = new MessageSettings.Transport(
            List.of("first", "last"), Map.of("first", Map.of("type", "test"), "last", Map.of("type", "test")), Map.of());
    private static final MessageSettings DEFAULTS = new MessageSettings(
            List.of("im"), Map.of("im", ROUTE), Map.of(), 100, 8);
    private static final Map<String, String> SINGLE = Map.of("x-chth-message-im-providers", "first");

    private record Transport() implements MessageTransport<String> {
        public String name() { return "im"; }
        public Class<String> attributes() { return String.class; }
        public List<Field> fields() { return List.of(); }
        public String resolve(MessageContext context) {
            return switch (context.correlationId()) {
                case "transport-invalid" -> throw new IllegalArgumentException("private");
                case "transport-fault" -> throw new IllegalStateException("private");
                case "transport-null" -> null;
                default -> "resolved-" + context.correlationId();
            };
        }
    }

    @FunctionalInterface
    private interface Prepare {
        List<Delivery> prepare(String name, String resolved, String correlation);
    }

    private record Factory(Prepare prepare) implements MessageProviderFactory<String> {
        public String type() { return "test"; }
        public String transport() { return "im"; }
        public Class<String> attributes() { return String.class; }
        public List<Field> fields() { return List.of(); }
        public MessageProvider<String> create(ProviderConfiguration config) {
            return (message, context) -> prepare.prepare(config.name(), message, context.correlationId());
        }
    }

    private record Unit(String label, Supplier<DeliveryOutcome> send) implements Delivery {
        public DeliveryTarget target() { return new DeliveryTarget(label); }
        public DeliveryOutcome execute() { return send.get(); }
    }

    private static MessageService gateway(DeliveryExecutor executor, Prepare prepare) {
        var catalog = new MessageCatalog(DEFAULTS, List.of(new Transport()), List.of(new Factory(prepare)));
        return new MessageService(new MessageResolver(catalog), new DeliveryPlanner(DEFAULTS), executor);
    }

    private static List<String> statuses(DeliveryReport report) {
        return report.deliveries().stream().map(DeliveryResult::status).toList();
    }

    @Test
    void planEverythingBeforeCalling() {
        var sendsAfterInvalidPlan = new AtomicInteger();
        var unit = new Unit(null, () -> { sendsAfterInvalidPlan.incrementAndGet(); return ACCEPTED; });
        try (var executor = new DeliveryExecutor(DEFAULTS)) {
            var service = gateway(executor, (name, resolved, correlation) -> {
                if ("first".equals(name)) return List.of(unit);
                if ("invalid".equals(correlation)) throw new IllegalArgumentException("private@example.invalid");
                return Collections.nCopies(Integer.parseInt(correlation), unit);
            });
            for (String count : List.of("invalid", "0", "100")) {
                var failure = assertThrows(DeliveryPlanner.Invalid.class,
                        () -> service.send(REQUEST, Map.of(), count));
                assertEquals(List.of("transports.im.providers.last: invalid value"), failure.errors());
                assertNull(failure.getCause());
            }
            assertEquals(0, sendsAfterInvalidPlan.get());
            var report = service.send(REQUEST, Map.of(), "99");
            assertTrue(report.successful());
            assertEquals(100, sendsAfterInvalidPlan.get());
            assertEquals(100, report.deliveries().getLast().unit());
            assertEquals("first", report.deliveries().getFirst().provider());
            assertEquals("last", report.deliveries().getLast().provider());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"provider-fault", "provider-null", "null-element", "target-fault",
            "transport-fault", "transport-null"})
    void internalPreparationFaultNeverSendsOrExposesPluginDetails(String fault) {
        var sends = new AtomicInteger();
        var unit = new Unit(null, () -> { sends.incrementAndGet(); return ACCEPTED; });
        try (var executor = new DeliveryExecutor(DEFAULTS)) {
            var service = gateway(executor, (name, resolved, correlation) -> {
                if ("first".equals(name)) return List.of(unit);
                return switch (fault) {
                    case "provider-fault" -> throw new IllegalStateException("private");
                    case "provider-null" -> null;
                    case "null-element" -> Collections.singletonList(null);
                    case "target-fault" -> List.of(new Delivery() {
                        public DeliveryTarget target() { throw new IllegalArgumentException("private"); }
                        public DeliveryOutcome execute() { return unit.execute(); }
                    });
                    default -> List.of(unit);
                };
            });
            var error = assertThrows(DeliveryPlanner.Failure.class, () -> service.send(REQUEST, Map.of(), fault));
            assertFalse(error.toString().contains("private"));
            assertNull(error.getCause());
            assertEquals(0, sends.get());
        }
    }

    @Test
    void collectsPreparationErrorsAndRejectsAnEmptyPlan() {
        assertThrows(DeliveryPlanner.Invalid.class, () -> new DeliveryPlanner(DEFAULTS).plan(List.of()));
        try (var executor = new DeliveryExecutor(DEFAULTS)) {
            var service = gateway(executor, (name, resolved, correlation) -> List.of());
            for (String id : List.of("id", "transport-invalid")) {
                var failure = assertThrows(DeliveryPlanner.Invalid.class, () -> service.send(REQUEST, Map.of(), id));
                assertEquals(List.of("transports.im.providers.first: invalid value",
                        "transports.im.providers.last: invalid value"), failure.errors());
            }
        }
    }

    @Test
    void returnsOrderedSanitizedOutcomesAfterWorkerFailure() {
        var invocations = new AtomicInteger();
        var last = new CountDownLatch(1);
        var local = new InheritableThreadLocal<String>();
        local.set("private");
        try (var executor = new DeliveryExecutor(DEFAULTS)) {
            var service = gateway(executor, (name, resolved, correlation) -> List.of(
                    new Unit("private@example.invalid", () -> {
                        invocations.incrementAndGet();
                        await(last);
                        throw new IllegalStateException("private");
                    }),
                    new Unit(null, () -> {
                        invocations.incrementAndGet();
                        return new DeliveryOutcome("failed", "private@example.invalid", "private");
                    }),
                    new Unit("channel-3", () -> {
                        invocations.incrementAndGet();
                        last.countDown();
                        if (local.get() != null || !"resolved-trace".equals(resolved) || !"trace".equals(correlation)) {
                            throw new IllegalStateException();
                        }
                        return ACCEPTED;
                    })));
            var report = service.send(REQUEST, SINGLE, "trace");
            assertEquals(List.of("unknown", "failed", "accepted"), statuses(report));
            assertFalse(report.successful());
            assertEquals(3, invocations.get());
            assertNull(report.deliveries().getFirst().target());
            assertNull(report.deliveries().get(1).reference());
            assertEquals("rejected", report.deliveries().get(1).error());
            assertEquals(new DeliveryResult(3, "im", "first", "channel-3", "accepted", "ref-123", null),
                    report.deliveries().getLast());
        } finally {
            local.remove();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, SECONDS)) throw new AssertionError("Latch timed out");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void boundsWorkersAndReservesTheWholePlanAcrossRequests() throws Exception {
        var active = new AtomicInteger();
        var peakAcrossRequests = new AtomicInteger();
        var started = new CountDownLatch(8);
        var release = new CountDownLatch(1);
        try (var executor = new DeliveryExecutor(DEFAULTS); var callers = Executors.newVirtualThreadPerTaskExecutor()) {
            var service = gateway(executor, (name, resolved, count) -> Collections.nCopies(Integer.parseInt(count),
                    new Unit(null, () -> {
                        peakAcrossRequests.accumulateAndGet(active.incrementAndGet(), Math::max);
                        started.countDown();
                        await(release);
                        active.decrementAndGet();
                        return ACCEPTED;
                    })));
            var first = callers.submit(() -> service.send(REQUEST, SINGLE, "4"));
            var second = callers.submit(() -> service.send(REQUEST, SINGLE, "5"));
            try {
                assertTrue(started.await(3, SECONDS));
                assertThrows(DeliveryExecutor.Refused.class, () -> service.send(REQUEST, SINGLE, "92"));
            } finally {
                release.countDown();
            }
            assertTrue(first.get().successful());
            assertTrue(second.get().successful());
            assertEquals(8, peakAcrossRequests.get());
        }
    }

    @Test
    void enforcesAdmissionAndCancelsQueuedWorkOnInterruption() throws Exception {
        var limits = new MessageSettings(null, null, null, 3, 1, 1, 4, 1000, 5000);
        var started = new CountDownLatch(1);
        var calls = new AtomicInteger();
        var response = new CompletableFuture<DeliveryReport>();
        try (var executor = new DeliveryExecutor(limits)) {
            var service = gateway(executor, (name, resolved, correlation) -> Collections.nCopies(2,
                    new Unit(null, () -> {
                        calls.incrementAndGet();
                        started.countDown();
                        await(new CountDownLatch(1));
                        return ACCEPTED;
                    })));
            Thread caller = Thread.startVirtualThread(() -> {
                var report = service.send(REQUEST, SINGLE, "id");
                if (Thread.interrupted()) response.complete(report);
            });
            assertTrue(started.await(3, SECONDS));
            assertThrows(DeliveryExecutor.Refused.class, () -> service.send(REQUEST, SINGLE, "id"));
            caller.interrupt();
            assertEquals(List.of("unknown", "failed"), statuses(response.get(2, SECONDS)));
        }
        assertEquals(1, calls.get());
    }

    @Test
    void timeoutsRetainRunningCapacityAndExpireQueuedWork() throws Exception {
        var limits = new MessageSettings(null, null, null, 2, 1, 2, 2, 150, 1000);
        var calls = new AtomicInteger();
        var release = new CompletableFuture<Void>();
        try (var executor = new DeliveryExecutor(limits)) {
            var service = gateway(executor, (name, resolved, count) -> Collections.nCopies(Integer.parseInt(count),
                    new Unit(null, () -> {
                        calls.incrementAndGet();
                        release.join(); // Simulate a provider that ignores interruption.
                        return ACCEPTED;
                    })));
            try {
                var report = service.send(REQUEST, SINGLE, "2");
                assertEquals(List.of("unknown", "failed"), statuses(report));
                assertEquals("timeout", report.deliveries().getFirst().error());
                assertThrows(DeliveryExecutor.Refused.class, () -> service.send(REQUEST, SINGLE, "2"));
                // One free queue slot cannot help when every worker is still running an expired effect.
                assertThrows(DeliveryExecutor.Refused.class, () -> service.send(REQUEST, SINGLE, "1"));
            } finally {
                release.complete(null);
            }
        }
        assertEquals(1, calls.get());
    }

    @Test
    void aTimedOutProviderDoesNotConsumeItsSiblingsExecutionBudget() {
        var limits = new MessageSettings(null, null, null, 2, 1, 1, 2, 200, 1000);
        var started = new CountDownLatch(1);
        try (var executor = new DeliveryExecutor(limits)) {
            var service = gateway(executor, (name, resolved, correlation) -> List.of(
                    new Unit(null, () -> {
                        started.countDown();
                        await(new CountDownLatch(1));
                        return ACCEPTED;
                    }),
                    new Unit(null, () -> ACCEPTED)));
            assertEquals(List.of("unknown", "accepted"), statuses(service.send(REQUEST, SINGLE, "id")));
            assertEquals(0, started.getCount());
        }
    }

    @Test
    void requiresPositiveConfirmationAndFiltersReferences() {
        try (var executor = new DeliveryExecutor(DEFAULTS)) {
            var service = gateway(executor, (name, resolved, correlation) -> List.of(
                    new Unit(null, () -> null),
                    new Unit(null, () -> new DeliveryOutcome("ok", null, null)),
                    new Unit(null, () -> new DeliveryOutcome("unknown", "private", "vendor body")),
                    new Unit(null, () -> new DeliveryOutcome("accepted", "private@example.invalid", null))));
            var report = service.send(REQUEST, SINGLE, "id");
            assertEquals(List.of("unknown", "unknown", "unknown", "accepted"), statuses(report));
            for (var result : report.deliveries()) assertNull(result.reference());
            assertEquals("unconfirmed", report.deliveries().get(2).error());
        }
    }

    @Test
    void closingDrainsAcceptedWorkAndRefusesNewCalls() throws Exception {
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var executor = new DeliveryExecutor(DEFAULTS);
        var service = gateway(executor, (name, resolved, correlation) -> List.of(new Unit(null, () -> {
            started.countDown();
            await(release);
            return ACCEPTED;
        })));
        try (var callers = Executors.newVirtualThreadPerTaskExecutor()) {
            var send = callers.submit(() -> service.send(REQUEST, SINGLE, "id"));
            assertTrue(started.await(3, SECONDS));
            var close = callers.submit(executor::close);
            release.countDown();
            close.get(3, SECONDS);
            assertTrue(send.get(3, SECONDS).successful());
            assertThrows(DeliveryExecutor.Refused.class, () -> service.send(REQUEST, SINGLE, "id"));
        } finally {
            release.countDown();
            executor.close();
        }
    }

    @Test
    void fiveArgumentSettingsStillSupportSerialExecution() {
        var serial = new MessageSettings(null, null, null, 100, 1);
        assertTrue(serial.replyTimeoutMs() > serial.dispatchTimeoutMs());
    }

    @Test
    void bindsLimitsAndRejectsBudgetsShorterThanAllWaves() {
        var context = new ApplicationContextRunner().withUserConfiguration(MessageCatalog.class);
        context.run(application -> {
            var settings = application.getBean(MessageSettings.class);
            assertEquals(450000, settings.replyTimeoutMs());
            assertEquals(390000, settings.dispatchTimeoutMs());
        });
        String prefix = "chthonios.service.message.";
        context.withPropertyValues(prefix + "reply-timeout-ms=389999").run(application ->
                assertNotNull(application.getStartupFailure()));
        context.withPropertyValues(prefix + "max-units=5", prefix + "max-outstanding=5", prefix + "concurrency=2",
                prefix + "unit-timeout-ms=100", prefix + "reply-timeout-ms=500", prefix + "max-plans=3")
                .run(application -> {
                    var settings = application.getBean(MessageSettings.class);
                    assertEquals(300, settings.dispatchTimeoutMs());
                    assertEquals(3, settings.maxPlans());
                });
    }
}
