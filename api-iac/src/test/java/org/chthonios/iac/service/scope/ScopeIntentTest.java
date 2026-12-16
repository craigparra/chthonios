package org.chthonios.iac.service.scope;

import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.model.core.*;
import org.chthonios.iac.service.controller.*;
import org.chthonios.iac.service.publication.*;
import org.chthonios.knative.conf.KnativeProperties;
import org.chthonios.knative.sdk.Knative;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.chthonios.iac.service.scope.ScopeWriterTest.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ScopeIntentTest {
    static List<String> engines() { return ScopeDatabase.engines(); }
    final ScopeWriterTest w = new ScopeWriterTest();
    final Knative transport = mock(Knative.class);
    final AtomicInteger external = new AtomicInteger();
    final Set<String> received = ConcurrentHashMap.newKeySet();
    final byte[] input = {1, 2};
    final DestinationRef target = new DestinationRef("one","reviews");
    final Address destination = new Address(new TypeKey(API, PublishRequest.KIND),"one","reviews");
    KnativeProperties properties;
    IntentStore store;
    PublishRequest request;

    void setup(ScopeDatabase db, URI endpoint) throws Exception {
        w.f.signIn("admin");
        properties = new KnativeProperties(Map.of("trusted",new KnativeProperties.Connection(endpoint,"Bearer private")));
        store = new IntentStore(db.jdbc, properties, w.f.limits);
        var directory = mock(PublicationDirectory.class);
        when(directory.resolve(target)).thenReturn("trusted");
        var publications = new ResourcePublications(w.f.mapper,"urn:test:iac");
        var publisher = new ExplicitPublisher(directory,w.f.authenticator,publications,db.jdbc,w.context,transport);
        var controller = new CloudEventDestinationController(
                new StoreAndForwardController(new NoopController(API,PublishRequest.KIND),w.repository),
                null,publisher,publications);
        w.context.getBeanFactory().registerSingleton("intentStore",store);
        w.context.getBeanFactory().registerSingleton(API + "/cloudeventdestination/controller",controller);
        w.repository.storeResource(new CloudEventDestination(new ResourceMetadata("reviews","one"),
                new CloudEventDestinationSpec("trusted")));
        request = new PublishRequest("org.example.review","review",w.f.mapper.readTree("{\"x\":1}"),false);
    }

    PublicationReceipt publish() throws Exception {
        return (PublicationReceipt) w.service.execute(API,"one",PublishRequest.KIND,"reviews","publish",request,false);
    }

    @AfterEach void clear() { w.clear(); }
    int committedIntents() { return w.f.db.jdbc.queryForObject("select count(*) from scope_intent", Integer.class); }
    int dryRunIntents() { return committedIntents(); }
    int externalCallsBeforeRejection() { return external.get(); }
    int recipientEffects() { return received.size(); }
    void expire() { w.f.db.jdbc.update("update scope_intent set due_at=0"); }
    String state() { return w.f.db.jdbc.queryForObject("select delivery_state from scope_intent",String.class); }

    @ParameterizedTest @MethodSource("engines")
    void unsupported(String engine) throws Exception {
        try (var db = w.setup(engine)) {
            setup(db, URI.create("http://127.0.0.1:1/unused"));
            var unknown = new NoopController(API,"Unknown") {
                @Override public Object execute(String ns, String name, String verb, Object context) throws Exception {
                    external.incrementAndGet();
                    return w.service.create(w.item("child"));
                }
                @Override public Resource createResource(Resource resource) { external.incrementAndGet(); return resource; }
                @Override public Resource getResource(String ns, String name) { external.incrementAndGet(); return null; }
            };
            w.context.getBeanFactory().registerSingleton(API + "/unknown/controller",unknown);
            for (boolean preview : List.of(true,false)) {
                assertThrows(BadRequestException.class, () ->
                        w.service.execute(API,"one","Unknown","name","send",null,preview));
                assertThrows(BadRequestException.class, () -> w.f.run(() ->
                        w.service.create(new Resource(API,"Unknown",new ResourceMetadata("nested","one")),preview)));
                assertThrows(BadRequestException.class, () -> w.f.run(() -> w.service.get(API,"one","Unknown","name")));
            }
            assertEquals(0, externalCallsBeforeRejection());
            assertTrue(db.jdbc.queryForList("select 1 from resources where name='child'").isEmpty());
            w.service.execute(API,"one",PublishRequest.KIND,"reviews","publish",request,true);
            w.commits.execute(new Request("preview","publish",destination,Optional.empty(),true), input, () -> {
                publish();
                return null;
            });
            assertEquals(0, dryRunIntents());
            verifyNoInteractions(transport);
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void nestedAndAdvice(String engine) throws Exception {
        try (var db = w.setup(engine)) {
            var producer = mock(org.apache.camel.ProducerTemplate.class);
            var definition = new CustomResourceDefinitionSpec();
            var advice = new CustomResourceAdvice();
            advice.setVerbs(List.of("create"));
            var action = new CustomResourceAction();
            action.setUri("direct:no-send");
            advice.setActions(List.of(action));
            definition.setAdvice(List.of(advice));
            var cache = mock(org.chthonios.iac.service.ResourceLocalCache.class);
            var registry = mock(org.chthonios.iac.service.ResourceRegistry.class);
            when(registry.getResourceRepository()).thenReturn(w.repository);
            when(cache.getCustomResourceDefinition(any(Resource.class)))
                    .thenReturn(new CustomResourceDefinition(new GlobalMetadata("test"),definition));
            var advised = new CustomResourceAdviceController(new NoopController(API,"Test"),cache,
                    producer,w.f.mapper,null,registry,w.context);
            w.context.getBeanFactory().registerSingleton(API + "/test/controller",advised);
            for (var position : CustomResourceAdvice.Advice.values()) {
                advice.setAdvice(position);
                assertThrows(BadRequestException.class, () ->
                        w.service.create(new Resource(API,"Test",new ResourceMetadata("example","one")),true));
            }
            verifyNoInteractions(producer);
            var nested = new StoreAndForwardController(new NoopController(API,"Nested") {
                @Override public String getKind() {
                    external.incrementAndGet();
                    return super.getKind();
                }
                @Override public Object execute(String ns, String name, String verb, Object input) {
                    external.incrementAndGet();
                    return null;
                }
                @Override public Resource getResource(String ns, String name) {
                    external.incrementAndGet();
                    return w.item(name);
                }
                @Override public Resource listResource(Resource resource) {
                    external.incrementAndGet();
                    return resource;
                }
            },w.repository);
            assertAll(
                    () -> assertThrows(BadRequestException.class, () -> w.f.run(() -> nested.execute("one","n","send",null))),
                    () -> assertThrows(BadRequestException.class, () -> w.f.run(() -> nested.getResource("one","n"))),
                    () -> assertThrows(BadRequestException.class, () -> w.f.run(() -> nested.listResource(w.item("n")))),
                    () -> assertEquals(0,externalCallsBeforeRejection()));
            assertThrows(BadRequestException.class, () -> w.f.run(() ->
                    w.service.transform(List.of("groovy(untrusted)"),w.item("test"),"update",null)));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void inheritedOperators(String engine) throws Exception {
        try (var db = w.setup(engine)) {
            var session = new RuleSessionController(API,KIND);
            session.updateResource(resource -> { external.incrementAndGet(); return resource; });
            var template = new TemplateController(API,KIND,w.repository,null);
            template.deleteResource((ns,name) -> { external.incrementAndGet(); return w.item(name); });
            template.patchResource((ns,name,spec) -> { external.incrementAndGet(); return w.item(name); });
            w.repository.storeResource(w.item("n"));
            var changed = w.item("n");
            changed.setSpec(Map.of("a",2));
            var update = new StoreAndForwardController(session,w.repository);
            var delete = new StoreAndForwardController(template,w.repository);
            assertAll(
                    () -> assertThrows(BadRequestException.class, () -> w.f.run(() -> update.updateResource(changed))),
                    () -> assertThrows(BadRequestException.class, () -> w.f.run(() -> delete.deleteResource("one","n"))),
                    () -> assertThrows(BadRequestException.class, () -> w.f.run(() -> template.patchResource("one","n",Map.of()))),
                    () -> assertEquals(0,externalCallsBeforeRejection()));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void protectedSelector(String engine) throws Exception {
        try (var db = w.setup(engine)) {
            var selectors = new ResourceSelectors();
            selectors.setFieldSelectors(List.of("groovy(untrusted)"));
            w.repository.storeResource(w.item("test"));
            assertThrows(BadRequestException.class, () -> w.service.deleteCollection(
                    API,"one",KIND,selectors,true,0,10));
            assertEquals(1,w.committedMembers().size());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void staleLeaseAndRetarget(String engine) throws Exception {
        try (var db = w.setup(engine)) {
            setup(db, URI.create("http://127.0.0.1:1/unused"));
            publish();
            var old = store.claim(3,30000);
            assertNotNull(old);
            expire();
            var fresh = store.claim(3,30000);
            assertNotNull(fresh);
            store.finish(old,"delivered",0);
            assertEquals("leased",state());
            expire();
            assertNull(store.claim(2,30000));
            assertEquals("failed",state());
            var destination = new CloudEventDestination(new ResourceMetadata("reviews","one"),
                    new CloudEventDestinationSpec("other"));
            w.repository.storeResource(destination,false);
            assertThrows(org.chthonios.core.lang.ServiceUnavailableException.class,this::publish);
            assertEquals(1,committedIntents());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void unsupportedUpload(String engine) throws Exception {
        try (var db = w.setup(engine)) {
            var storage = mock(org.chthonios.iac.service.document.DocumentStore.class);
            var writer = new org.chthonios.iac.service.document.DocumentWriter(
                    storage,w.repository,java.time.Duration.ofHours(1));
            try {
                var file = new org.springframework.mock.web.MockMultipartFile("file","upload","text/plain",input);
                assertThrows(BadRequestException.class, () -> writer.write(file,"one","text/plain",null,doc -> null));
                verifyNoInteractions(storage);
            } finally { writer.destroy(); }
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void crashAfterSend(String engine) throws Exception {
        try (var db = w.setup(engine)) {
            setup(db, URI.create("http://127.0.0.1:1/unused"));
            var basis = w.bases.acquire(Set.of(w.f.a));
            var operation = new Request("approval","publish",destination,Optional.of(basis.token()),false);
            var receipts = new ArrayList<PublicationReceipt>();
            w.commits.execute(operation,input,() -> {
                receipts.add(publish());
                if (receipts.size()==1) throw new SQLException("retry","40001");
                return null;
            });
            assertEquals(2,receipts.size());
            assertEquals(receipts.getFirst().id(), receipts.getLast().id());
            assertEquals(1, committedIntents());
            verifyNoInteractions(transport);
            String audit = db.jdbc.queryForObject("select record_data from scope_audit where operation_id='approval'",String.class);
            assertTrue(audit.contains("admin"));
            assertTrue(audit.contains(basis.entries().getFirst().revision().toString()));
            assertFalse(audit.contains(basis.token()));
            String payload = db.jdbc.queryForObject("select payload from scope_intent",String.class);
            assertFalse(payload.contains("Bearer private"));
            w.repository.storeResource(w.item("later"));
            assertNotEquals(basis.entries().getFirst(),w.state());
            w.commits.execute(operation,input,() -> fail("replayed operation"));
            var keys = new ArrayList<String>();
            var dead = new IntentDispatcher(store,intent -> {
                keys.add(intent.event().id());
                received.add(keys.getLast());
                throw new AssertionError("worker death");
            },3,30000,1000);
            assertThrows(AssertionError.class,dead::dispatchNext);
            var restarted = new IntentDispatcher(store,intent -> {
                keys.add(intent.event().id());
                received.add(keys.getLast());
            },3,30000,1000);
            assertFalse(restarted.dispatchNext());
            expire();
            assertTrue(restarted.dispatchNext());
            assertFalse(restarted.dispatchNext());
            var firstDeliveryKey = keys.getFirst();
            var retriedDeliveryKey = keys.getLast();
            assertEquals(2,keys.size());
            assertEquals(receipts.getLast().id(),firstDeliveryKey);
            assertEquals(firstDeliveryKey, retriedDeliveryKey);
            assertEquals(1, recipientEffects());
            assertEquals("delivered",state());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void rollbackAndBoundedRetries(String engine) throws Exception {
        try (var db = w.setup(engine)) {
            setup(db, URI.create("http://127.0.0.1:1/unused"));
            var worker = new IntentDispatcher(store,intent -> {
                external.incrementAndGet();
                throw new java.io.IOException();
            },2,30000,1000);
            assertThrows(SQLException.class, () -> w.f.run(() -> {
                publish();
                assertThrows(IllegalStateException.class,worker::dispatchNext);
                throw new SQLException("abort");
            }));
            assertThrows(IllegalStateException.class, () -> w.f.run(() -> {
                publish();
                w.f.coordinator.current().stagePolicy(() -> {
                    assertEquals(1,committedIntents());
                    // Another connection polling between insert and commit cannot see the new row.
                    var poll = java.util.concurrent.CompletableFuture.supplyAsync(worker::dispatchNext);
                    assertFalse(poll.orTimeout(5,java.util.concurrent.TimeUnit.SECONDS).join());
                    throw new IllegalStateException("abort after staging");
                });
                return null;
            }));
            assertEquals(0,committedIntents());
            assertTrue(db.jdbc.queryForList("select 1 from scope_audit").isEmpty());
            w.f.run(() -> { publish(); return publish(); });
            assertEquals(2,committedIntents());
            for (int i=0;i<2;i++) {
                expire();
                assertTrue(worker.dispatchNext());
                assertTrue(worker.dispatchNext());
            }
            expire();
            assertFalse(worker.dispatchNext());
            assertEquals(4,external.get());
            assertEquals(2,db.jdbc.queryForObject("select count(*) from scope_intent where delivery_state='failed'",Integer.class));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void loopbackAcknowledgement(String engine) throws Exception {
        var receiver = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        receiver.createContext("/events",exchange -> {
            try (exchange) {
                var headers = exchange.getRequestHeaders();
                if ("Bearer private".equals(headers.getFirst("Authorization")) &&
                        "{\"x\":1}".equals(new String(exchange.getRequestBody().readAllBytes(),UTF_8)))
                    received.add(headers.getFirst("ce-id"));
                exchange.sendResponseHeaders(external.incrementAndGet()==1 ? 503 : 204,-1);
            }
        });
        receiver.start();
        try (var db = w.setup(engine)) {
            setup(db, URI.create("http://127.0.0.1:"+receiver.getAddress().getPort()+"/events"));
            var receipt = publish();
            try (var worker = new IntentDispatcher(store,properties,3,30000,1000)) {
                assertTrue(worker.dispatchNext());
                assertEquals("pending",state());
                expire();
                assertTrue(worker.dispatchNext());
                assertEquals("delivered",state());
                assertEquals(2,external.get());
                assertEquals(Set.of(receipt.id()),received);
            }
        } finally { receiver.stop(0); }
    }
}
