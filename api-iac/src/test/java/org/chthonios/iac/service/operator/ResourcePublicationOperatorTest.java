package org.chthonios.iac.service.operator;

import org.apache.camel.CamelContext;
import org.apache.camel.support.DefaultExchange;
import org.chthonios.core.lang.ConflictException;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.iac.conf.IacSecurity;
import org.chthonios.iac.model.core.*;
import org.chthonios.iac.service.ResourceService;
import org.chthonios.iac.service.scope.RepositoryParticipation;
import org.chthonios.iac.service.publication.PublicationDirectory;
import org.chthonios.iac.service.publication.PublicationSettings;
import org.chthonios.iac.service.publication.ResourcePublications;
import org.chthonios.knative.bus.BinaryCloudEvents;
import org.chthonios.knative.model.Publication;
import org.chthonios.knative.sdk.Knative;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.util.TestSocketUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import tools.jackson.databind.ObjectMapper;

import java.util.*;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAC;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "chthonios.camel.master.enabled=false",
        "chthonios.service.iac.event.topic.uri=seda:native-events?multipleConsumers=true",
        "chthonios.service.iac.event.queue.uri=direct:native",
        "chthonios.service.iac.event.queue.uri.params=",
        "chthonios.service.iac.event.queue.uri.sdk.params=",
        "chthonios.service.iac.knative.producer.source=urn:test:iac",
        "chthonios.service.iac.publication.default-connection=test",
        "chthonios.service.knative.receiver.enabled=true",
        "chthonios.service.knative.receiver.path=/trusted/trigger",
        "chthonios.service.knative.receiver.grants[0].source=urn:sender",
        "chthonios.service.knative.receiver.grants[0].authorization=Bearer broker"
})
@AutoConfigureMockMvc
@ActiveProfiles("in-memory")
@DirtiesContext
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ResourcePublicationOperatorTest {
    private static final String API = "iac.chthonios.org/v1";

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry properties) {
        int ldap = TestSocketUtils.findAvailableTcpPort();
        int port = TestSocketUtils.findAvailableTcpPort();
        properties.add("spring.ldap.embedded.port", () -> ldap);
        properties.add("chthonios.service.knative.connections.test.url", () -> "http://127.0.0.1:" + port);
        for (String service : List.of("iam", "iac", "datastore")) {
            properties.add("chthonios.service." + service + ".db.jdbc-url", () ->
                    "jdbc:h2:mem:native-" + service + ";INIT=CREATE SCHEMA IF NOT EXISTS " + service
                            + "\\;SET SCHEMA " + service);
        }
    }

    @Autowired RepositoryParticipation writer;
    @Autowired ResourcePublications publications;
    @Autowired CamelContext camel;
    @Autowired ObjectMapper mapper;
    @Autowired @Qualifier("resourceService") ResourceService service;
    @MockitoBean Knative transport;
    @MockitoSpyBean RoleOperator roles;

    private static Event event(String name) {
        var event = Event.normal("pending").withContext(Map.of("order", "100"));
        event.setMetadata(new ResourceMetadata(name, "orders"));
        return event;
    }

    @Test
    void forwardsCommittedOccurrence() {
        var directory = mock(PublicationDirectory.class);
        var sender = mock(Knative.class);
        var operator = new ResourcePublicationOperator(directory, publications, sender);
        var event = event("pending");
        var targets = new LinkedHashMap<DestinationRef, String>();
        targets.put(new DestinationRef("default", "one"), "first");
        targets.put(new DestinationRef("default", "two"), "second");
        when(directory.select(event, "create")).thenReturn(targets);
        doThrow(new IllegalStateException("unavailable")).when(sender).send(eq("first"), any());

        var exchange = new DefaultExchange(camel);
        var topicId = UUID.randomUUID().toString();
        exchange.getIn().setBody(event);
        exchange.getIn().setHeaders(new HashMap<>(Map.of(
                IAC_EVENT_ID, topicId, IAC_EVENT_RESOURCE_ID, "resource-id", IAC_EVENT_TIMESTAMP, "456",
                IAC_EVENT_VERB, "create", CORRELATION_ID, "cid", IAM_AUTH_DETAILS, "private",
                IAM_PASSPHRASE, "private", IAC_EVENT_EXEC_CONTEXT, "input", IAC_EVENT_EXEC_RESULT, "result",
                "Authorization", "private")));
        operator.process(exchange);
        var messages = ArgumentCaptor.forClass(Publication.class);
        verify(sender, times(2)).send(anyString(), messages.capture());
        for (var sent : messages.getAllValues()) {
            assertEquals("org.chthonios.iac.v1.Event", sent.type());
            assertEquals(topicId, sent.id());
            assertEquals("urn:test:iac", sent.source());
            assertEquals("cid", sent.correlationId());
            assertEquals(mapper.valueToTree(event), sent.data());
            assertEquals(Map.of("ce-verb", "create", IAC_EVENT_ID, topicId, IAC_EVENT_RESOURCE_ID, "resource-id",
                    IAC_EVENT_API_VERSION, API, IAC_EVENT_KIND, "Event", IAC_EVENT_NAME, "pending",
                    IAC_EVENT_NAMESPACE, "orders", IAC_EVENT_TIMESTAMP, "456", IAC_EVENT_VERB, "create"), sent.extensions());
            assertEquals("cid", BinaryCloudEvents.headers(sent).get("ce-cid"));
        }
        assertEquals(1, operator.failureCount());
    }

    @Test
    void repeatedWriteWithoutAnnotationsPreservesStoredRevision() throws Exception {
        var event = Event.normal("created");
        event.setMetadata(new ResourceMetadata("unchanged-event", "changes"));
        service.create(event, false);
        var loaded = (Event) service.get(event.getApiVersion(), "changes", "Event", "unchanged-event");
        assertEquals(1, Resource.Annotations.get(service.update(loaded, false), Resource.Annotations.REVISION));
        loaded.withNote("modified");
        service.update(loaded, false);
        var again = Event.normal("created").withNote("modified");
        again.setMetadata(new ResourceMetadata("unchanged-event", "changes"));
        again.getSpec().setTime(event.getSpec().getTime());
        var saved = service.update(again, false);
        assertEquals(2, Resource.Annotations.get(saved, Resource.Annotations.REVISION));
        assertEquals(event.getId(), saved.getId());
        service.delete(saved);
    }

    @Test
    void authenticatedReloadAndReappliedManifestAreSilent() throws Exception {
        var context = new ResourceEventContext();
        context.setAuthenticationDetails(new AuthenticationDetails("default", "editor", List.of("iac"),
                List.of("iac:write"), null, List.of(), Long.MAX_VALUE));
        service.withContext(context);
        try {
            String name = "unchanged-authenticated";
            var original = event(name);
            Resource.Annotations.add(original, "review", "pending");
            service.create(original, false);
            var loaded = (Event) service.get(API, "orders", "Event", name);
            assertEquals("editor", Resource.Annotations.get(loaded, Resource.Annotations.CREATED_BY));
            assertEquals(1, Resource.Annotations.get(service.update(loaded, false), Resource.Annotations.REVISION));

            var manifest = event(name);
            manifest.getSpec().setTime(original.getSpec().getTime());
            Resource.Annotations.add(manifest, "review", "pending");
            assertEquals(1, Resource.Annotations.get(service.update(manifest, false), Resource.Annotations.REVISION));
            verify(transport, timeout(5000)).send(eq("test"), argThat(p -> matches(p, name, "create")));
            verify(transport, after(300).never()).send(anyString(), argThat(p -> matches(p, name, "update")));

            Resource.Annotations.add(manifest, "review", "done");
            assertEquals(2, Resource.Annotations.get(service.update(manifest, false), Resource.Annotations.REVISION));
            assertThrows(ConflictException.class, () -> service.update(loaded.withNote("stale"), false));
            verify(transport, timeout(5000)).send(eq("test"), argThat(p -> matches(p, name, "update")));
        } finally {
            ThreadLocalState.clear();
        }
    }

    @Test
    void callerEditsBeforeCommitCannotRedirectTheStoredSnapshot() throws Exception {
        String name = "detached";
        writer.run("create", API, "Event", "orders", name, false, () -> {
            var returned = (Event) service.create(event(name), false);
            returned.withNote("never stored");
            returned.getMetadata().setNamespace("different");
            returned.setId("edited");
            return null;
        });
        var saved = (Event) service.get(API, "orders", "Event", name);
        var messages = ArgumentCaptor.forClass(Publication.class);
        verify(transport, timeout(5000)).send(eq("test"), argThat(p -> matches(p, name, "create")));
        verify(transport, atLeastOnce()).send(eq("test"), messages.capture());
        var sent = messages.getAllValues().stream().filter(p -> matches(p, name, "create")).findFirst().orElseThrow();
        assertEquals("orders", sent.extensions().get(IAC_EVENT_NAMESPACE));
        assertEquals(saved.getId(), sent.extensions().get(IAC_EVENT_RESOURCE_ID));
        assertEquals(mapper.valueToTree(saved), sent.data());
    }

    @Test
    void realWritesAndActionsReachTheLocalWatcher() throws Exception {
        var event = event("native-test");
        service.create(event, true);
        service.create(event, false);
        verify(transport, timeout(5000)).send(eq("test"), argThat(p -> matches(p, "native-test", "create")));
        service.get(API, "orders", "Event", "native-test");
        service.list(API, "orders", "Event", ResourceSelectors.emptySet(), 0, 10);
        service.update(event, false);
        service.update(event.withNote("changed"), true);
        service.update(event, false);
        service.delete(event);
        var producer = new Producer(new ResourceMetadata("notify", "orders"), new ProducerSpec("log:notification?showBody=false"));
        service.create(producer, false);
        service.execute(API, "orders", "Producer", "notify", "send", Map.of("body", "private"), false);
        verify(transport, timeout(5000)).send(eq("test"), argThat(p -> matches(p, "notify", "send")
                && !p.data().toString().contains("private")));
        verify(transport, timeout(5000)).send(eq("test"), argThat(p -> matches(p, "native-test", "delete")
                && "changed".equals(p.data().at("/spec/note").asString())));
        verify(transport).send(eq("test"), argThat(p -> matches(p, "native-test", "update")));
        verify(transport, times(3)).send(eq("test"), argThat(p -> "native-test".equals(p.extensions().get(IAC_EVENT_NAME))));
    }

    private static boolean matches(Publication event, String name, String verb) {
        return name.equals(event.extensions().get(IAC_EVENT_NAME)) && verb.equals(event.extensions().get("ce-verb"));
    }

    @Test
    void nativeVerbFilteringIncludesQualifiedKindsAndOmitsAbsentNamespace() {
        var directory = mock(PublicationDirectory.class);
        var sender = mock(Knative.class);
        var operator = new ResourcePublicationOperator(directory, publications, sender);
        when(directory.select(any(), anyString())).thenReturn(Map.of(new DestinationRef("default", "one"), "first"));
        var exchange = new DefaultExchange(camel);
        exchange.getIn().setHeader(IAC_EVENT_ID, "id");
        exchange.getIn().setHeader(IAC_EVENT_TIMESTAMP, "123");
        exchange.getIn().setBody(new CloudEventDestination(new ResourceMetadata("test", "orders"),
                new CloudEventDestinationSpec("test")));
        for (String verb : List.of("get", "list", "publish")) {
            exchange.getIn().setHeader(IAC_EVENT_VERB, verb);
            operator.process(exchange);
        }
        verifyNoInteractions(sender);
        exchange.getIn().setBody(new Resource("context.chthonios.org/v2", "Statement", new GlobalMetadata("global")));
        exchange.getIn().setHeader(IAC_EVENT_VERB, "patch");
        operator.process(exchange);
        var message = ArgumentCaptor.forClass(Publication.class);
        verify(sender).send(eq("first"), message.capture());
        var published = message.getValue();
        assertEquals("org.chthonios.context.v2.Statement", published.type());
        assertFalse(published.data().path("metadata").has("namespace"));
        assertFalse(BinaryCloudEvents.headers(published).containsKey(IAC_EVENT_NAMESPACE));
    }

    @Test
    void nativeAndExplicitResourcesUseLogicalNamespaces() {
        Map<String, Object> headers = Map.of(IAC_EVENT_ID, "id", IAC_EVENT_VERB, "create", IAC_EVENT_TIMESTAMP, "123");
        var destination = new CloudEventDestination(new ResourceMetadata("test", "default"),
                new CloudEventDestinationSpec("test"));
        assertEquals("", destination.getMetadata().getNamespace());
        for (var resource : List.of(destination, new Resource(API, "Event", new ResourceMetadata("test", null)))) {
            assertEquals("default", publications.safeData(resource).at("/metadata/namespace").asString());
            var sent = publications.nativeEvent(resource, headers);
            assertEquals("default", sent.data().at("/metadata/namespace").asString());
            assertEquals("default", BinaryCloudEvents.headers(sent).get(IAC_EVENT_NAMESPACE));
        }
        var namespace = new Namespace(new GlobalMetadata("orders"));
        assertFalse(publications.safeData(namespace).path("metadata").has("namespace"));
        assertFalse(BinaryCloudEvents.headers(publications.nativeEvent(namespace, headers)).containsKey(IAC_EVENT_NAMESPACE));
    }

    @Test
    void unsupportedAmbientTransactionRejectsWrites(
            @Autowired @Qualifier(JDBC_TEMPLATE_IAC) JdbcTemplate jdbc) {
        var transactions = new TransactionTemplate(new JdbcTransactionManager(jdbc.getDataSource()));
        transactions.executeWithoutResult(status ->
                assertThrows(org.springframework.transaction.IllegalTransactionStateException.class,
                        () -> service.create(event("ambient"), false)));
        assertThrows(org.chthonios.core.lang.ResourceNotFoundException.class,
                () -> service.get(API, "orders", "Event", "ambient"));
    }

    // First, because it stubs the live transport: an earlier test's events, still being sent, would break the stubbing.
    @Order(1)
    @Test
    void committedWriteSurvivesFailedHandoffAndRollbackSendsNothing() throws Exception {
        doThrow(new IllegalStateException("local queue full")).when(transport)
                .send(eq("test"), argThat(p -> matches(p, "committed", "create")));
        for (String name : List.of("rolled-back", "committed")) {
            var work = (java.util.concurrent.Callable<Void>) () -> {
                service.create(event(name), false);
                verify(transport, after(100).never()).send(anyString(), argThat(p -> matches(p, name, "create")));
                if (name.equals("rolled-back")) throw new java.io.IOException("abort");
                return null;
            };
            if (name.equals("rolled-back")) {
                assertThrows(java.io.IOException.class,
                        () -> writer.run("create", API, "Event", "orders", name, false, work));
                assertThrows(org.chthonios.core.lang.ResourceNotFoundException.class,
                        () -> service.get(API, "orders", "Event", name));
            } else {
                writer.run("create", API, "Event", "orders", name, false, work);
            }
        }
        verify(transport, timeout(5000)).send(eq("test"), argThat(p -> matches(p, "committed", "create")));
        verify(transport, never()).send(anyString(), argThat(p -> matches(p, "rolled-back", "create")));
        assertNotNull(service.get(API, "orders", "Event", "committed"));
    }

    @Test
    void rejectsEmbeddedIdentityAndExecutionBeforeAndAfterPersistence() throws Exception {
        var auth = new AuthenticationDetails("default", "alice", List.of("iac"), List.of("iac:write"),
                List.of("editors"), List.of(), 1);
        var context = new ResourceEventContext(event("origin"), "cause", 123L, "create", "alice", auth,
                "passphrase", "input", "result");
        var unsafe = event("unsafe").withContext(context);
        assertThrows(IllegalArgumentException.class, () -> publications.safeData(unsafe));
        assertThrows(IllegalArgumentException.class, () -> publications.safeData(mapper.convertValue(unsafe, Map.class)));
        assertThrows(IllegalArgumentException.class, () -> publications.safeData(List.of(Map.of("nested", auth))));
        assertThrows(IllegalArgumentException.class, () -> publications.safeData(mapper.valueToTree(auth)));
        assertThrows(IllegalArgumentException.class, () -> publications.safeData(Map.of("nested", Map.of("executeResult", "secret"))));
        assertEquals("100", publications.safeData(event("ok")).at("/spec/context/order").asString());
        service.create(unsafe, false);
        var stored = (Event) service.get(API, "orders", "Event", "unsafe");
        assertNotNull(stored.getSpec().getContext());
        assertThrows(IllegalArgumentException.class, () -> publications.safeData(stored));
        verify(transport, after(400).never()).send(anyString(), argThat(p -> matches(p, "unsafe", "create")));
    }

    @Test
    void disabledForwardingKeepsOrdinaryOperatorsRunning(@Autowired PublicationSettings settings) throws Exception {
        settings.setMode(PublicationSettings.Mode.DISABLED);
        try {
            service.publishEvent(new Resource("rbac.chthonios.org/v1", "Role",
                    new ResourceMetadata("local-only", "orders")), "update");
            verify(roles, timeout(5000)).process(argThat(exchange ->
                    "local-only".equals(exchange.getIn().getHeader(IAC_EVENT_NAME))));
            verify(transport, after(300).never()).send(anyString(), argThat(p -> matches(p, "local-only", "update")));
        } finally {
            settings.setMode(PublicationSettings.Mode.AUTO);
        }
    }

    @Test
    void onlyReceiverPostUsesBrokerVerification(@Autowired MockMvc http,
            @Autowired @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping mappings) throws Exception {
        var delivery = post("/trusted/trigger").contentType("application/json").content("{}")
                .header("ce-source", "urn:sender").header("ce-id", "1").header("ce-type", "received")
                .header("ce-specversion", "1.0");
        http.perform(delivery).andExpect(status().isForbidden());
        http.perform(delivery.header("Authorization", "Bearer broker")).andExpect(status().isAccepted());
        http.perform(post("/resources").header("Authorization", "Bearer broker")
                .contentType("application/json").content("{}")).andExpect(status().isUnauthorized());
        http.perform(get("/trusted/trigger").header("Authorization", "Bearer broker")).andExpect(status().isUnauthorized());
        http.perform(post("/trusted/trigger/extra").header("Authorization", "Bearer broker")).andExpect(status().isUnauthorized());
        for (String collision : List.of("/resources", "/namespaces/test/Producer/name/send", "/documents/orders")) {
            assertThrows(IllegalStateException.class, () -> ReflectionTestUtils.invokeMethod(
                    IacSecurity.class, "checkReceiverPath", mappings, collision));
        }
    }
}
