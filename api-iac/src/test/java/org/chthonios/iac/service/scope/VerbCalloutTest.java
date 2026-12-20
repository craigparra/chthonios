package org.chthonios.iac.service.scope;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.Processor;
import org.apache.camel.impl.DefaultCamelContext;
import org.apache.camel.support.DefaultExchange;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.bus.ExpressionRoutes;
import org.chthonios.iac.model.core.*;
import org.chthonios.iac.service.ResourceRegistry;
import org.chthonios.iac.service.controller.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** A verb whose advice calls another service, which may use this server before it replies. */
class VerbCalloutTest {
    static List<String> engines() { return ScopeDatabase.engines(); }
    static final String API = "callout.test/v1";
    static final String KIND = "Test";
    final ScopeWriterTest w = new ScopeWriterTest();
    final ProducerTemplate producer = mock(ProducerTemplate.class);
    final ExpressionRoutes expressions = mock(ExpressionRoutes.class);
    final AtomicInteger calls = new AtomicInteger();

    /** What the called service does before it replies. */
    @FunctionalInterface interface Callee { void run() throws Exception; }

    @AfterEach void clear() { w.clear(); }

    private ScopeDatabase setup(String engine, boolean scopes, CustomResourceAction action, Callee callee) throws Exception {
        var db = w.connect(new ScopeDatabase(engine, false), scopes);
        var advice = new CustomResourceAdvice();
        advice.setAdvice(CustomResourceAdvice.Advice.values()[0]);
        advice.setVerbs(List.of("rescore"));
        advice.setActions(List.of(action));
        var spec = new CustomResourceDefinitionSpec();
        spec.setApiVersion(API);
        spec.setKind(KIND);
        spec.setAdvice(List.of(advice));
        spec.setVerbs(List.of("create", "get", "rescore"));
        w.repository.storeResource(new CustomResourceDefinition(new GlobalMetadata("callout-test-v1-test"), spec));
        var registry = mock(ResourceRegistry.class);
        when(registry.getResourceRepository()).thenReturn(w.repository);
        w.context.getBeanFactory().registerSingleton(API + "/test/controller", new CustomResourceAdviceController(
                new StoreAndForwardController(new NoopController(API, KIND), w.repository),
                w.cache, producer, w.f.mapper, expressions, registry, w.context));
        when(producer.request(eq("direct:callee"), any(Processor.class))).thenAnswer(call -> {
            calls.incrementAndGet();
            callee.run();
            var exchange = new DefaultExchange(new DefaultCamelContext());
            exchange.getMessage().setBody("{\"rescored\":1}");
            return exchange;
        });
        return db;
    }

    private static CustomResourceAction callOut() {
        var action = new CustomResourceAction();
        action.setUri("direct:callee");
        return action;
    }

    private void store() throws Exception {
        w.repository.storeResource(new Resource(API, KIND, new ResourceMetadata("one", "ns")));
        clearInvocations(w.events);
    }

    private Object rescore() throws Exception {
        return w.service.execute(API, "ns", KIND, "one", "rescore", null, false);
    }

    /** A callback is another request, so it has its own thread and database connection. */
    private static void request(Callee work) throws Exception {
        try {
            CompletableFuture.runAsync(() -> {
                try { work.run(); } catch (Exception e) { throw new RuntimeException(e); }
            }).get();
        } catch (ExecutionException e) {
            throw new Exception("callback failed", e.getCause());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void theCalledServiceCanReadTheResourceAndWrite(String engine) throws Exception {
        try (var db = setup(engine, false, callOut(), () -> {
            assertEquals(0, w.publications());
            request(() -> {
                assertEquals("one", w.repository.queryResource(API, KIND, "ns", "one").getMetadata().getName());
                w.repository.storeResource(w.item("score"));
            });
        })) {
            store();
            assertEquals("{rescored=1}", String.valueOf(rescore()));
            assertEquals(1, calls.get());
            assertNotNull(w.repository.queryResource(ScopeWriterTest.API, ScopeWriterTest.KIND, "one", "score"));
            verify(w.events, times(1)).publishEvent(any(), eq("rescore"), any(), any());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void aFailedCallIsNotRepeatedOrPublished(String engine) throws Exception {
        try (var db = setup(engine, false, callOut(), () -> { throw new IllegalStateException("callee down"); })) {
            store();
            assertEquals("callee down", assertThrows(IllegalStateException.class, this::rescore).getMessage());
            assertEquals(1, calls.get());
            assertEquals(0, w.publications());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void scopesStillRefuseToCallOut(String engine) throws Exception {
        try (var db = setup(engine, true, callOut(), () -> {})) {
            store();
            assertEquals("Unsupported protected operation", assertThrows(BadRequestException.class, this::rescore).getMessage());
            assertEquals(0, calls.get());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void adviceThatStaysInTheServerKeepsItsTransaction(String engine) throws Exception {
        var action = new CustomResourceAction();
        action.setExpression(new ExpressionSpec("simple", "x"));
        try (var db = setup(engine, false, action, () -> {})) {
            store();
            when(expressions.evaluate(any(), any(), any())).thenAnswer(call -> {
                assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
                calls.incrementAndGet();
                return "done";
            });
            rescore();
            assertEquals(1, calls.get());
        }
    }
}
