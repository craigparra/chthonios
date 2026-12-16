package org.chthonios.iac.sdk;

import org.apache.camel.Exchange;
import org.apache.camel.support.DefaultExchange;
import org.apache.camel.impl.DefaultCamelContext;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.iac.model.core.*;
import org.chthonios.iac.model.rbac.*;
import org.chthonios.iac.service.*;
import org.chthonios.iac.service.controller.ResourceController;
import org.chthonios.iac.service.publication.*;
import org.chthonios.knative.model.Publication;
import org.chthonios.knative.sdk.Knative;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.TestSocketUtils;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.util.*;
import java.util.concurrent.Executors;

import static org.chthonios.core.bus.Headers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ResourceKnativeEventTest {
    private static final String SOURCE = "urn:test:iac";
    private static final String TYPE = "org.example.review";
    private static final String API = "iac.chthonios.org/v1";
    private static final String KIND = "CloudEventDestination";
    private static final DestinationRef DEFAULT = new DestinationRef("default", "reviews");
    private static final DestinationRef NAMED = new DestinationRef("sales", "ledger");
    private final ObjectMapper mapper = JsonMapper.builder().build();
    private final PublicationSettings settings = new PublicationSettings();
    private final PublicationDirectory directory = mock(PublicationDirectory.class);
    private final ResourcePublications publications = new ResourcePublications(mapper, SOURCE);
    private final ResourceLocalCache cache = mock(ResourceLocalCache.class);
    private final ResourceRegistry registry = mock(ResourceRegistry.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final ListableBeanFactory beans = mock(ListableBeanFactory.class);
    private final Knative transport = mock(Knative.class);
    private final ResourceEventContext ctx = new ResourceEventContext();
    private final List<Map<String, Object>> registrations = new ArrayList<>();
    private ExplicitPublisher publisher;
    private ResourceKnativeEvent adapter;

    @BeforeEach
    void setUp() throws Exception {
        settings.setDefaultDestination("default/reviews");
        settings.setDefaultConnection("automatic");
        settings.setMode(PublicationSettings.Mode.DISABLED);
        when(directory.resolve(DEFAULT)).thenReturn("first");
        when(directory.resolve(NAMED)).thenReturn("second");
        var auth = new ResourceAuthenticator(registry, cache, null, mapper, null);
        when(registry.getCanonicalKind(KIND)).thenReturn(KIND);
        when(jdbc.queryForList(anyString())).thenReturn(registrations);
        var event = mock(ResourceController.class);
        when(event.getApiVersion()).thenReturn(API);
        when(event.getKind()).thenReturn("Event");
        when(beans.getBeansOfType(ResourceController.class)).thenReturn(Map.of("event", event));
        publisher = new ExplicitPublisher(directory, auth, publications, jdbc, beans, transport);
        adapter = new ResourceKnativeEvent(settings, publisher);
        ctx.id = "native-id";
        ctx.verb = "patch";
        ctx.resource = new Resource("context.chthonios.org/v1", "Statement",
                new ResourceMetadata("audit", "sales"), Map.of("ready", true));
        caller("alice", "iac:write");
        ThreadLocalState.putCorrelationId("trace-123");
    }

    @AfterEach
    void clear() {
        ThreadLocalState.headers.remove();
    }

    private void caller(String user, String scope) {
        var details = new AuthenticationDetails("default", user, List.of(), List.of(scope), null, List.of(), 0);
        ThreadLocalState.headers.get().put(IAM_AUTH_DETAILS, mapper.writeValueAsString(details));
    }

    private ExplicitPublisher.Execution nativeTrigger() {
        Exchange event = new DefaultExchange(new DefaultCamelContext());
        event.getIn().setHeader(IAC_EVENT_ID, ctx.id);
        event.getIn().setHeader(IAC_EVENT_VERB, ctx.verb);
        return ExplicitPublisher.captureNative(event);
    }

    @Test
    void defaultAndNamedAreIndependent() throws Exception {
        try (var ignored = nativeTrigger().activate()) {
            adapter.sendCloudEvent(SOURCE, TYPE, ctx);
            adapter.sendCloudEventTo("sales/ledger", SOURCE, TYPE, ctx, Map.of("review", 42));
        }
        var captured = ArgumentCaptor.forClass(Publication.class);
        verify(transport).send(eq("first"), captured.capture());
        var sent = captured.getValue();
        assertNotEquals(ctx.id, sent.id());
        assertEquals(ctx.id, sent.extensions().get("x-chth-causation-id"));
        assertEquals(mapper.valueToTree(ctx.resource), sent.data());
        assertEquals("trace-123", sent.correlationId());
        assertEquals("patch", sent.extensions().get("ce-verb"));
        verify(transport).send(eq("second"), captured.capture());
        var named = captured.getValue();
        assertNotEquals(sent.id(), named.id());
        assertEquals(TYPE, named.type());
        assertEquals(42, named.data().path("review").asInt());
        verify(cache, times(2)).getRoleBindingsForKind(API, KIND);
        verify(cache).getNamespaceParents("");
        verify(cache).getNamespaceParents("sales");
        verifyNoMoreInteractions(transport);
    }

    private void restrictLedger() throws Exception {
        var role = new Role();
        role.setSpec(new RoleSpec(List.of(new ResourceRule(List.of("publish"), List.of(KIND),
                List.of("ledger"), List.of("iac.chthonios.org")))));
        var binding = new RoleBinding();
        binding.setMetadata(new ResourceMetadata("publishers", "sales"));
        binding.setSpec(new RoleBindingSpec(List.of(new ResourceRef("User", "alice", "rbac.chthonios.org")),
                new ResourceRef("Role", "publisher", "rbac.chthonios.org")));
        when(cache.getRoleBindingsForKind(API, KIND)).thenReturn(List.of(binding));
        when(cache.getRole("sales", "publisher")).thenReturn(role);
    }

    @Test
    void executingAuthorityOnlyAndNoFallback() throws Exception {
        restrictLedger();
        ctx.authenticationDetails = mapper.readValue(ThreadLocalState.headers.get().get(IAM_AUTH_DETAILS),
                AuthenticationDetails.class);
        caller("bob", "iac:write");
        assertThrows(UnauthorisedAccessException.class,
                () -> adapter.sendCloudEventTo("sales/ledger", SOURCE, TYPE, ctx, "no"));
        caller("alice", "iac:read");
        assertThrows(UnauthorisedAccessException.class, () -> adapter.sendCloudEvent(SOURCE, TYPE, ctx));
        caller("alice", "iac:write");
        when(directory.resolve(new DestinationRef("sales", "missing"))).thenThrow(IllegalStateException.class);
        assertThrows(IllegalStateException.class,
                () -> adapter.sendCloudEventTo("sales/missing", SOURCE, TYPE, ctx, "no"));
        settings.setDefaultDestination("reviews");
        assertThrows(BadRequestException.class, () -> adapter.sendCloudEvent(SOURCE, TYPE, ctx));
        assertThrows(BadRequestException.class,
                () -> adapter.sendCloudEventTo("https://example.invalid", SOURCE, TYPE, ctx, "no"));
        verifyNoInteractions(transport);
    }

    @Test
    void asynchronousExecutionUsesImmutableTrustedTriggerAndRestoresCaller() throws Exception {
        restrictLedger();
        var trusted = nativeTrigger();
        caller("bob", "iac:write");
        var denied = nativeTrigger();
        ctx.id = "forged";
        ctx.verb = "delete";
        ctx.passphrase = "private";
        try (var executor = Executors.newSingleThreadExecutor()) {
            executor.submit(() -> {
                caller("alice", "iac:write");
                var outer = ThreadLocalState.headers.get();
                try (var session = ExplicitPublisher.unbound().activate()) {
                    try (var match = trusted.activate()) {
                        caller("bob", "iac:read");
                        adapter.sendCloudEventTo("sales/ledger", SOURCE, TYPE, ctx, ctx.resource);
                    }
                    try (var match = denied.activate()) {
                        caller("alice", "iac:write");
                        assertThrows(UnauthorisedAccessException.class,
                                () -> adapter.sendCloudEventTo("sales/ledger", SOURCE, TYPE, ctx, "no"));
                    }
                    assertThrows(UnauthorisedAccessException.class, () -> adapter.sendCloudEvent(SOURCE, TYPE, ctx));
                }
                assertSame(outer, ThreadLocalState.headers.get());
                return null;
            }).get();
        }
        var captured = ArgumentCaptor.forClass(Publication.class);
        verify(transport).send(eq("second"), captured.capture());
        assertEquals(Map.of("ce-verb", "patch", "x-chth-causation-id", "native-id"), captured.getValue().extensions());
        assertEquals("trace-123", captured.getValue().correlationId());
        verifyNoMoreInteractions(transport);
    }

    @Test
    void unverifiedContextCannotSupplyCauseOrVerb() throws Exception {
        try (var ignored = ExplicitPublisher.local("fire").activate()) {
            adapter.sendCloudEvent(SOURCE, TYPE, ctx, "yes");
        }
        var captured = ArgumentCaptor.forClass(Publication.class);
        verify(transport).send(eq("first"), captured.capture());
        assertEquals(Map.of("ce-verb", "fire"), captured.getValue().extensions());
        assertThrows(BadRequestException.class, () -> publisher.publish(DEFAULT, SOURCE, TYPE, null, ctx.id, "no"));
    }

    @Test
    void rejectsPrivateDataAndWrongSource() {
        var stored = new Resource(API, "Event", new ResourceMetadata("item", "sales"),
                Map.of("context", Map.of("authenticationDetails", Map.of("subject", "private"),
                        "executeContext", "secret", "executeResult", false)));
        for (var data : List.of(ctx, mapper.valueToTree(ctx), stored, mapper.valueToTree(stored))) {
            assertThrows(BadRequestException.class, () -> adapter.sendCloudEvent(SOURCE, TYPE, ctx, data));
        }
        assertEquals(4, publications.rejectionCount());
        assertThrows(BadRequestException.class, () -> adapter.sendCloudEvent("urn:other", TYPE, ctx));
        assertThrows(BadRequestException.class, () -> adapter.sendCloudEvent(SOURCE, "", ctx));
        verifyNoInteractions(transport);
    }

    @Test
    void protectsBuiltinsAndFreshRegistrations() throws Exception {
        assertThrows(BadRequestException.class, () -> adapter.sendCloudEvent(SOURCE, "org.chthonios.iac.v1.Event", ctx));
        String type = "org.example.v2.Order";
        publisher.validate(DEFAULT, SOURCE, type, null, null, "ok");
        var spec = new CustomResourceDefinitionSpec(false, "example.org/v2", "Order", null, null, null, false);
        registrations.add(Map.of("kind", "customresourcedefinition", "spec", mapper.writeValueAsBytes(spec)));
        assertThrows(BadRequestException.class, () -> adapter.sendCloudEvent(SOURCE, type, ctx));
        var resource = new ApiGroupSpecResource("Invoice", List.of("create"));
        var version = new ApiGroupSpecVersion("v3", List.of(resource));
        registrations.add(Map.of("kind", "apigroup", "name_val", "example.org",
                "spec", mapper.writeValueAsBytes(new ApiGroupSpec(List.of(version)))));
        assertThrows(BadRequestException.class, () -> adapter.sendCloudEvent(SOURCE, "org.example.v3.Invoice", ctx));
        verifyNoInteractions(transport);
    }

    @Test
    void emptyGroupsDoNotHideLaterRegistrations() throws Exception {
        registrations.add(Map.of("kind", "apigroup", "name_val", "absent.org"));
        registrations.add(Map.of("kind", "apigroup", "name_val", "null.org", "spec", mapper.writeValueAsBytes(null)));
        registrations.add(Map.of("kind", "apigroup", "name_val", "empty.org",
                "spec", mapper.writeValueAsBytes(new ApiGroupSpec())));
        var emptyVersion = new ApiGroupSpecVersion("v1", null);
        registrations.add(Map.of("kind", "apigroup", "name_val", "unused.org",
                "spec", mapper.writeValueAsBytes(new ApiGroupSpec(List.of(emptyVersion)))));
        var order = new CustomResourceDefinitionSpec(false, "example.org/v2", "Order", null, null, null, false);
        registrations.add(Map.of("kind", "customresourcedefinition", "spec", mapper.writeValueAsBytes(order)));

        adapter.sendCloudEvent(SOURCE, TYPE, ctx);
        verify(transport).send(eq("first"), any());
        assertThrows(BadRequestException.class, () -> adapter.sendCloudEvent(SOURCE, "org.example.v2.Order", ctx));
        verifyNoMoreInteractions(transport);
    }

    @Test
    void catalogueReadFailuresPreventHandoff() {
        registrations.add(Map.of("kind", "apigroup", "name_val", "broken.org", "spec", new byte[]{'['}));
        assertThrows(tools.jackson.core.JacksonException.class, () -> adapter.sendCloudEvent(SOURCE, TYPE, ctx));
        when(jdbc.queryForList(anyString())).thenThrow(IllegalStateException.class);
        assertThrows(IllegalStateException.class, () -> adapter.sendCloudEvent(SOURCE, TYPE, ctx));
        verifyNoInteractions(transport);
    }

    @Test
    void previewSurvivesNestedScopesAndValidatesWithoutMintingIds() throws Exception {
        var outer = ThreadLocalState.headers.get();
        outer.put(IAC_DRY_RUN, "true");
        outer.put("local", "retained");
        try (var ids = mockStatic(UUID.class, CALLS_REAL_METHODS); var scope = ExplicitPublisher.local("fire").activate()) {
            adapter.sendCloudEvent(SOURCE, TYPE, ctx);
            ThreadLocalState.headers.get().put(IAC_DRY_RUN, "false");
            try (var nested = ExplicitPublisher.local("create").activate()) {
                adapter.sendCloudEventTo("sales/ledger", SOURCE, TYPE, ctx, "test");
                assertThrows(BadRequestException.class, () -> adapter.sendCloudEvent("wrong", TYPE, ctx));
            }
            ids.verifyNoInteractions();
        }
        verify(directory).resolve(DEFAULT);
        verify(directory).resolve(NAMED);
        verifyNoInteractions(transport);
        assertSame(outer, ThreadLocalState.headers.get());
        assertEquals("true", outer.get(IAC_DRY_RUN));
        assertEquals("retained", outer.get("local"));
    }

    @Test
    void previewValidatesWireMetadataWithoutAllocatingIdsOrSending() throws Exception {
        ThreadLocalState.clear();
        try (var ids = mockStatic(UUID.class)) {
            publisher.validate(DEFAULT, SOURCE, TYPE, "update", null, mapper.nullNode());
            assertThrows(BadRequestException.class,
                    () -> publisher.validate(DEFAULT, SOURCE, TYPE, "patch,delete", null, "no"));
            assertThrows(BadRequestException.class,
                    () -> publisher.validate(DEFAULT, SOURCE, TYPE + "\n", null, null, "no"));
            ThreadLocalState.putCorrelationId("bad,correlation");
            assertThrows(BadRequestException.class,
                    () -> publisher.validate(DEFAULT, SOURCE, TYPE, null, null, "no"));
            ids.verifyNoInteractions();
        }
        verifyNoInteractions(transport);
    }

    @Test
    void assignsIdsOnceAndOnlyAcknowledgesAcceptedHandoff() throws Exception {
        ThreadLocalState.clear();
        var receipt = publisher.publish(DEFAULT, SOURCE, TYPE, null, null, mapper.nullNode());
        var captured = ArgumentCaptor.forClass(Publication.class);
        verify(transport).send(eq("first"), captured.capture());
        assertEquals(receipt.id(), captured.getValue().id());
        assertEquals(receipt.correlationId(), captured.getValue().correlationId());
        assertNotEquals(receipt.id(), receipt.correlationId());
        assertTrue(captured.getValue().data().isNull());
        doThrow(IllegalStateException.class).when(transport).send(anyString(), any());
        assertThrows(IllegalStateException.class, () -> publisher.publish(DEFAULT, SOURCE, TYPE, null, null, "x"));
    }

    @Nested
    @SpringBootTest(properties = {
            "chthonios.camel.master.enabled=false",
            "chthonios.service.iac.event.topic.uri=seda:explicit-events?multipleConsumers=true",
            "chthonios.service.iac.event.queue.uri=direct:explicit",
            "chthonios.service.iac.event.queue.uri.params=",
            "chthonios.service.iac.event.queue.uri.sdk.params=",
            "chthonios.service.iac.knative.producer.source=urn:test:iac",
            "chthonios.service.iac.publication.mode=disabled",
            "chthonios.service.iac.publication.default-destination=default/reviews"
    })
    @ActiveProfiles("in-memory")
    @DirtiesContext
    class ConfiguredApplication {
        @DynamicPropertySource
        static void settings(DynamicPropertyRegistry properties) {
            int ldap = TestSocketUtils.findAvailableTcpPort();
            int port = TestSocketUtils.findAvailableTcpPort();
            properties.add("spring.ldap.embedded.port", () -> ldap);
            properties.add("chthonios.service.knative.connections.test.url", () -> "http://127.0.0.1:" + port);
            for (String service : List.of("iam", "iac", "datastore")) {
                properties.add("chthonios.service." + service + ".db.jdbc-url", () ->
                        "jdbc:h2:mem:explicit-" + service + ";INIT=CREATE SCHEMA IF NOT EXISTS " + service
                                + "\\;SET SCHEMA " + service);
            }
        }

        @Autowired ResourceRepository store;
        @Autowired PublicationDirectory liveDirectory;
        @Autowired ResourceKnativeEvent liveAdapter;
        @MockitoBean Knative sender;

        @Test
        void sendsWithNativeForwardingDisabled() throws Exception {
            var destination = new CloudEventDestination(new ResourceMetadata("reviews", "default"),
                    new CloudEventDestinationSpec("test"));
            Resource.Annotations.created(destination);
            store.storeResource(destination);
            liveDirectory.refresh();
            assertThrows(BadRequestException.class,
                    () -> liveAdapter.sendCloudEvent(SOURCE, "org.chthonios.iac.v1.RuleSession", ctx));
            liveAdapter.sendCloudEvent(SOURCE, TYPE, ctx);
            verify(sender).send(eq("test"), any());
            verifyNoMoreInteractions(sender);
        }
    }
}
