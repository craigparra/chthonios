package org.chthonios.iac.api;

import com.sun.net.httpserver.HttpServer;
import org.apache.camel.ProducerTemplate;
import org.chthonios.core.auth.TokenChecker;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.core.lang.RemoteException;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.model.RemoteExchange;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.iac.model.core.*;
import org.chthonios.iac.model.rbac.*;
import org.chthonios.iac.sdk.ResourceEvent;
import org.chthonios.iac.sdk.Resources;
import org.chthonios.iac.service.ResourceService;
import org.chthonios.iac.service.ResourceLocalCache;
import org.chthonios.iac.service.ResourceRepository;
import org.chthonios.iac.service.publication.PublicationDirectory;
import org.chthonios.iac.service.publication.PublicationReceipt;
import org.chthonios.knative.model.Publication;
import org.chthonios.knative.sdk.Knative;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.TestSocketUtils;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.JsonNode;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.chthonios.core.bus.Headers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "chthonios.camel.master.enabled=false",
        "chthonios.service.iac.internal.queue.uri=direct:publish-test",
        "chthonios.service.iac.uri.sdk=direct:publish-test",
        "chthonios.service.iac.privileged.consumer.queue.uri=direct:publish-checked",
        "chthonios.service.iac.privileged.producer.queue.uri.fwd.iac=direct:publish-checked",
        "chthonios.service.iac.event.topic.uri=seda:publish-events?multipleConsumers=true",
        "chthonios.service.iac.event.queue.uri=direct:publish-events",
        "chthonios.service.iac.event.queue.uri.params=",
        "chthonios.service.iac.event.queue.uri.sdk.params=",
        "chthonios.service.iac.knative.producer.source=urn:test:iac",
        "chthonios.service.iac.publication.mode=restricted"
})
@ActiveProfiles("in-memory")
@DirtiesContext
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DestinationPublishTest {
    private static final String API = "iac.chthonios.org/v1";
    private static final String KIND = "CloudEventDestination";
    private static final String NAME = "agent-server";
    private static final String PATH = "/namespaces/default/CloudEventDestination/agent-server";
    private static final String PUBLISH = PATH + "/publish?apiVersion=" + API;
    private static final String TYPE = "org.chthonios.context.evidence.review";
    private static final String STATEMENT = """
            {"apiVersion":"context.chthonios.org/v1","kind":"Statement","metadata":{"namespace":"orders","name":"ledger-dependency"},"spec":{}}
            """;
    private static HttpServer server;

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry properties) throws java.io.IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int ldap = TestSocketUtils.findAvailableTcpPort();
        properties.add("spring.ldap.embedded.port", () -> ldap);
        properties.add("chthonios.service.knative.connections.test.url", () -> "http://127.0.0.1:" + server.getAddress().getPort());
        for (String service : List.of("iam", "iac", "datastore")) {
            properties.add("chthonios.service." + service + ".db.jdbc-url", () ->
                    "jdbc:h2:mem:publish-" + service + ";INIT=CREATE SCHEMA IF NOT EXISTS " + service
                            + "\\;SET SCHEMA " + service);
        }
    }

    @LocalServerPort int port;
    @Autowired ObjectMapper mapper;
    @Autowired ResourceRepository store;
    @Autowired ResourceLocalCache cache;
    @Autowired PublicationDirectory directory;
    @Autowired Resources sdk;
    @Autowired ProducerTemplate camel;
    @MockitoSpyBean TokenChecker tokens;
    @MockitoSpyBean Knative transport;
    @MockitoSpyBean ResourceEvent notifications;
    private final AtomicInteger posts = new AtomicInteger();
    private record Delivery(String id, JsonNode data, String authorization) {}
    private final BlockingQueue<Delivery> delivered = new LinkedBlockingQueue<>();
    private final HttpClient client = HttpClient.newHttpClient();

    @BeforeAll
    void configure() throws Exception {
        server.createContext("/", exchange -> {
            try (exchange) {
                posts.incrementAndGet();
                var headers = exchange.getRequestHeaders();
                delivered.add(new Delivery(headers.getFirst("ce-id"), mapper.readTree(exchange.getRequestBody()),
                        headers.getFirst("Authorization")));
                exchange.sendResponseHeaders(202, -1);
            }
        });
        server.start();
        save(new CloudEventDestination(new ResourceMetadata(NAME, "default"), new CloudEventDestinationSpec("test")));
        save(new Producer(new ResourceMetadata("ordinary", ""), new ProducerSpec("seda:ordinary")));
        save(new Aliases(new GlobalMetadata("test-destination-alias"), new AliasesSpec(API, KIND, List.of("targets"))));
        grant("publish", "alice");
        grant("get", "bob");
        directory.refresh();
    }

    private void grant(String verb, String user) throws Exception {
        var role = new Role();
        role.setApiVersion("rbac.chthonios.org/v1");
        role.setKind("Role");
        role.setMetadata(new ResourceMetadata(verb, ""));
        role.setSpec(new RoleSpec(List.of(new ResourceRule(List.of(verb), List.of(KIND),
                List.of(NAME), List.of("iac.chthonios.org")))));
        save(role);
        var binding = new RoleBinding();
        binding.setApiVersion(role.getApiVersion());
        binding.setKind("RoleBinding");
        binding.setMetadata(new ResourceMetadata(verb, ""));
        binding.setSpec(new RoleBindingSpec(List.of(new ResourceRef("User", user, "rbac.chthonios.org")),
                new ResourceRef("Role", verb, "rbac.chthonios.org")));
        save(binding);
    }

    private void save(Resource resource) throws Exception {
        Resource.Annotations.created(resource);
        store.storeResource(resource);
        cache.onChange(resource, "create");
    }

    @BeforeEach
    void caller() throws Exception {
        posts.set(0);
        for (String user : List.of("alice", "bob")) {
            doReturn(new AuthenticationDetails("default", user, List.of(), List.of("iac:write"), null, List.of(), 0))
                    .when(tokens).check(user);
        }
    }

    @AfterEach
    void clear() {
        ThreadLocalState.headers.remove();
    }

    @AfterAll
    void close() {
        if (server != null) server.stop(0);
        client.close();
    }

    private HttpResponse<String> request(String path, String user, String body, String... headers) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Authorization", "Bearer " + user).header("Content-Type", "application/json");
        if (headers.length > 0) request.headers(headers);
        if (body != null) request.POST(HttpRequest.BodyPublishers.ofString(body));
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private void assertDelivery(String id, JsonNode value) throws Exception {
        assertEquals(new Delivery(id, value, null), delivered.poll(5, TimeUnit.SECONDS));
    }

    @Test
    void firingAPreviewCannotPersistNestedChangesOrSend(
            @Autowired @Qualifier("resourceService") ResourceService resourceService) throws Exception {
        var rule = new RuleSet(new ResourceMetadata("preview", ""), """
                import org.chthonios.iac.model.core.Resource
                rule "preview" when $r : Resource() then
                    resourceService.annotate($r, "previewed", true);
                    knative.sendCloudEventTo("default/agent-server", cloudEventSource, "workflow", null, $r);
                    $r.getMetadata().setName("fired");
                end
                """);
        save(rule);
        var input = new Producer(new ResourceMetadata("nested", ""), new ProducerSpec("seda:nested"));
        save(input);
        String path = "/namespaces/default/RuleSet/preview/fire?apiVersion=" + API;
        for (String suffix : List.of("&dryRun=true", "&drRun=true", "&dryRun=false&drRun=true", "")) {
            var reply = request(path + suffix, "alice", mapper.writeValueAsString(input),
                    IAC_DRY_RUN, Boolean.toString(suffix.isEmpty()));
            assertEquals(200, reply.statusCode(), reply.body());
            assertEquals("fired", mapper.readTree(reply.body()).at("/metadata/name").asString());
        }

        var headers = new HashMap<>(Map.of(IAM_TOKEN, "alice", IAC_DRY_RUN, "true"));
        var result = sdk.execute(headers, API, "default", "rule-sets", "preview", "fire", input, false);
        assertEquals("fired", mapper.valueToTree(result.getBody()).at("/metadata/name").asString());
        assertEquals("true", headers.get(IAC_DRY_RUN));
        var fired = camel.requestBodyAndHeaders("direct:publish-test", mapper.writeValueAsString(input), Map.of(
                IAM_TOKEN, "alice", IAC_API_VERSION, API, IAC_KIND, "RuleSet", IAC_NAME, "preview",
                IAC_NAMESPACE, "default", IAC_VERB, "fire", "dryRun", "true", IAC_DRY_RUN, false), String.class);
        assertEquals("fired", mapper.readTree(fired).at("/metadata/name").asString());

        var outer = ThreadLocalState.headers.get();
        outer.put(IAM_AUTH_DETAILS, mapper.writeValueAsString(tokens.check("alice")));
        outer.put(IAC_DRY_RUN, "false");
        resourceService.execute(API, "", "RuleSet", "preview", "fire", input, true);
        assertSame(outer, ThreadLocalState.headers.get());
        assertEquals("false", outer.get(IAC_DRY_RUN));
        var stored = store.queryResource(API, "Producer", "", "nested");
        assertNull(Resource.Annotations.get(stored, "previewed"));
        verify(transport, never()).send(any(), any());
        verify(notifications, never()).publishEvent(any(), any(), any(), any());
    }

    @Test
    void publishesWithoutDestinationRead() throws Exception {
        assertEquals(403, request(PATH + "?apiVersion=" + API, "alice", null).statusCode());
        var reply = request(PUBLISH, "alice", STATEMENT, "Ce-Type", TYPE, "ce-verb", "update");
        assertEquals(202, reply.statusCode());
        var receipt = mapper.readValue(reply.body(), PublicationReceipt.class);
        var capture = ArgumentCaptor.forClass(Publication.class);
        verify(transport).send(eq("test"), capture.capture());
        var sent = capture.getValue();
        assertEquals(sent.id(), receipt.id());
        assertEquals(sent.correlationId(), receipt.correlationId());
        assertEquals(TYPE, sent.type());
        assertEquals("urn:test:iac", sent.source());
        assertEquals("update", sent.extensions().get("ce-verb"));
        assertEquals(mapper.readTree(STATEMENT), sent.data());
        assertDelivery(receipt.id(), mapper.readTree(STATEMENT));
        assertEquals(1, posts.get());
        verify(notifications).publishEvent(isA(CloudEventDestination.class), eq("publish"), isNull(), isNull());

        var result = sdk.execute(Map.of(IAM_TOKEN, "alice", "CE-Type", TYPE), API, "default", KIND,
                NAME, "publish", "quoted \"string\"\n", false);
        assertDelivery(mapper.valueToTree(result.getBody()).path("id").asString(), mapper.valueToTree("quoted \"string\"\n"));
        var response = camel.requestBodyAndHeaders("direct:publish-test", "null", Map.of(
                IAM_TOKEN, "alice", IAC_API_VERSION, API, IAC_KIND, KIND, IAC_NAME, NAME,
                IAC_NAMESPACE, "default", IAC_VERB, "publish", "ce-type", TYPE), String.class);
        assertDelivery(mapper.readTree(response).path("id").asString(), mapper.nullNode());
        verify(transport, times(3)).send(eq("test"), any());
        assertEquals(3, posts.get());
    }

    @Test
    void acceptsWholeJsonValuesWithoutTreatingBusinessDataAsAnExchange() throws Exception {
        var values = List.of(mapper.writeValueAsString("é \"test\"\n\\path"), "null", "[true, 42]", "false",
                "{\"headers\":{\"ce-id\":\"body\"},\"body\":{\"task\":17}}");
        for (String value : values) {
            var reply = request(PUBLISH.replace(KIND, "cloud-event-destinations"), "alice", value,
                    "ce-type", TYPE, "ce-source", "urn:spoofed", "ce-id", "caller", "X-Custom", "private");
            assertEquals(202, reply.statusCode());
            var receipt = mapper.readValue(reply.body(), PublicationReceipt.class);
            assertNotEquals("caller", receipt.id());
            assertDelivery(receipt.id(), mapper.readTree(value));
        }
        var capture = ArgumentCaptor.forClass(Publication.class);
        verify(transport, times(values.size())).send(eq("test"), capture.capture());
        for (int index = 0; index < values.size(); index++) {
            var sent = capture.getAllValues().get(index);
            assertEquals("urn:test:iac", sent.source());
            assertEquals(Map.of(), sent.extensions());
            assertEquals(mapper.readTree(values.get(index)), sent.data());
        }
        assertEquals(values.size(), posts.get());
    }

    @Test
    void anyPreviewFlagWinsAndStillChecksTheRequest() throws Exception {
        for (String query : List.of("&dryRun=true", "&drRun=true", "&dryRun=false&drRun=true",
                "&dryRun=true&drRun=false", "&dryRun=false&drRun=false")) {
            var reply = request(PUBLISH + query, "alice", "null", "ce-type", TYPE,
                    IAC_DRY_RUN, String.valueOf(!query.contains("true")));
            assertEquals(200, reply.statusCode());
            assertEquals(mapper.readTree("{\"dryRun\":true}"), mapper.readTree(reply.body()));
        }
        for (boolean argument : List.of(false, true)) {
            var result = sdk.execute(Map.of(IAM_TOKEN, "alice", "ce-type", TYPE, IAC_DRY_RUN,
                    Boolean.toString(!argument)), API, "default", KIND, NAME, "publish", List.of(42), argument);
            assertEquals(Map.of("dryRun", true), result.getBody());
        }
        var reply = camel.requestBodyAndHeaders("direct:publish-test", "null", Map.of(
                IAM_TOKEN, "alice", IAC_API_VERSION, API, IAC_KIND, KIND, IAC_NAME, NAME,
                IAC_NAMESPACE, "default", IAC_VERB, "publish", "ce-type", TYPE, IAC_DRY_RUN, true), String.class);
        assertEquals(mapper.readTree("{\"dryRun\":true}"), mapper.readTree(reply));
        assertEquals(400, request(PUBLISH + "&dryRun=true", "alice", "{}", "ce-type",
                "org.chthonios.iac.v1.Event").statusCode());
        assertEquals(403, request(PUBLISH + "&drRun=true", "bob", "{}", "ce-type", TYPE).statusCode());
        assertNoPublication();
    }

    @Test
    void busPreviewAliasesCannotBeOverriddenByFalse() throws Exception {
        for (String key : List.of("dryRun", "drRun")) {
            var reply = sdk.execute(Map.of(IAM_TOKEN, "alice", "ce-type", TYPE, key, "true"),
                    API, "default", KIND, NAME, "publish", Map.of("task", 1), false);
            assertEquals(Map.of("dryRun", true), reply.getBody());
        }
        assertNoPublication();
    }

    @Test
    void rejectsBracketedPreviewAndSelectorAliases() throws Exception {
        for (String suffix : List.of("&drRun%5B%5D=true", "&dryRun%5B%5D=true", "&drRun%5B0%5D=true",
                "&dryRun=false&drRun%5B%5D=true", "&drRun=false&drRun%5B%5D=true",
                "&dryRun=true&dryRun%5B%5D=false", "&apiVersion%5B%5D=other/v1")) {
            assertEquals(400, request(PUBLISH + suffix, "alice", "{}", "ce-type", TYPE,
                    IAC_DRY_RUN, "false").statusCode(), suffix);
        }
        assertEquals(400, request(PATH + "/publish?apiVersion%5B%5D=" + API, "alice", "{}",
                IAC_API_VERSION, API, "ce-type", TYPE).statusCode());
        assertNoPublication();
    }

    @Test
    void sdkDestinationAliasesKeepPreview() throws Exception {
        var remote = remoteClient();
        for (Resources client : List.of(sdk, remote)) {
            for (String alias : List.of("cloud-event-destinations", "targets")) {
                var headers = new HashMap<>(Map.of(IAM_TOKEN, "alice", "ce-type", TYPE, IAC_DRY_RUN, "true"));
                var reply = client.execute(headers, API, "default", alias, NAME, "publish", "test", false);
                assertEquals(Map.of("dryRun", true), reply.getBody());
            }
        }
        assertNoPublication();
    }

    private Resources remoteClient() {
        var remote = new Resources() {
            @Override protected String getRemoteUri() { return "direct:publish-test"; }
        };
        remote.setProducer(camel);
        remote.setObjectMapper(mapper);
        return remote;
    }

    @Test
    void remoteAliasRejectsConflictingNameBeforeSdkOverwritesIt() throws Exception {
        var headers = new HashMap<>(Map.of(IAM_TOKEN, "alice", "ce-type", TYPE, IAC_NAME, "other"));
        assertThrows(BadRequestException.class, () -> remoteClient().execute(headers, API, "default", "targets",
                NAME, "publish", "test", false));
        assertNoPublication();
    }

    @Test
    void remoteAliasRejectsRepeatedTypeBeforeCamelCollapsesIt() throws Exception {
        var headers = new HashMap<>(Map.of(IAM_TOKEN, "alice", "ce-type", TYPE, "CE-Type", "org.example.other"));
        assertThrows(BadRequestException.class, () -> remoteClient().execute(headers, API, "default", "targets",
                NAME, "publish", "test", false));
        assertNoPublication();
    }

    @Test
    void unrelatedSdkPublishKeepsItsOwnMetadata() throws Exception {
        var client = new Resources() {
            @Override
            public <In, Out> RemoteExchange<Out> request(RemoteExchange<In> input, RemoteExchange<Out> response,
                                                        TypeReference<Out> type) {
                response.setHeaders(input.getHeaders());
                return response;
            }
        };
        var headers = new HashMap<>(Map.of("ce-type", "one,two", "dryRun", "legacy", IAC_NAME, "before"));
        var result = client.execute(headers, "example.org/v1", "default", "Newsletter", "after", "publish", "news", false);
        assertEquals("one,two", result.getHeader("ce-type"));
        assertEquals("legacy", result.getHeader("dryRun"));
        assertEquals("after", result.getHeader(IAC_NAME));
    }

    @Test
    void rejectsAmbiguousMetadataOrInvalidInput() throws Exception {
        assertEquals(400, request(PUBLISH, "alice", "{}", "ce-type", TYPE, "Ce-Type", TYPE).statusCode());
        for (var repeated : Map.of("ce-verb", "update", IAC_DRY_RUN, "false", IAC_VERB, "publish",
                IAC_NAME, NAME, CORRELATION_ID, "correlation").entrySet()) {
            String key = repeated.getKey();
            String value = repeated.getValue();
            assertEquals(400, request(PUBLISH, "alice", "{}", key, value, key.toUpperCase(Locale.ROOT), value,
                    "ce-type", TYPE).statusCode(), key);
        }
        for (String key : List.of(IAC_API_VERSION, IAC_NAMESPACE, IAC_KIND, IAC_NAME, IAC_VERB, IAC_DRY_RUN)) {
            assertEquals(400, request(PUBLISH, "alice", "{}", "ce-type", TYPE, key, "other").statusCode(), key);
        }
        assertEquals(400, request(PATH + "/send?apiVersion=" + API, "alice", "{}", "ce-type", TYPE,
                IAC_VERB, "publish").statusCode());
        assertEquals(400, request(PATH + "/publish", "alice", "{}", "ce-type", TYPE).statusCode());
        assertEquals(400, request(PUBLISH, "alice", "{}").statusCode());
        for (String suffix : List.of("&dryRun=no", "&drRun=off", "&dryRun=true&dryRun=false",
                "&drRun=true&drRun=false", "&apiVersion=" + API)) {
            assertEquals(400, request(PUBLISH + suffix, "alice", "{}", "ce-type", TYPE).statusCode(), suffix);
        }
        for (String bad : List.of("true false", "{", "{\"k\":1,\"k\":2}", "{\"executeContext\":{}}")) {
            assertEquals(400, request(PUBLISH, "alice", bad, "ce-type", TYPE).statusCode());
        }
        assertThrows(BadRequestException.class, () -> sdk.execute(Map.of("ce-type", TYPE, "CE-TYPE", TYPE),
                API, "default", KIND, NAME, "publish", "test", false));
        assertThrows(BadRequestException.class, () -> sdk.execute(Map.of("ce-type", TYPE, IAC_NAME, "other"),
                API, "default", KIND, NAME, "publish", "test", false));
        assertThrows(BadRequestException.class, () -> sdk.execute(Map.of("ce-type", TYPE, "X-Chth-Iac-Verb", "publish"),
                API, "default", KIND, NAME, "send", "test", false));
        assertNoPublication();
    }

    @Test
    void rejectsDeniedAndUnresolvedTargets() throws Exception {
        assertEquals(403, request(PUBLISH, "bob", "{}", "ce-type", TYPE).statusCode());
        assertThrows(RemoteException.class, () -> sdk.execute(Map.of(IAM_TOKEN, "bob", "ce-type", TYPE),
                API, "default", KIND, NAME, "publish", "test", false));
        assertEquals(404, request(PUBLISH.replace(NAME, "absent"), "alice", "{}", "ce-type", TYPE).statusCode());
        save(new CloudEventDestination(new ResourceMetadata("unknown", "default"), new CloudEventDestinationSpec("missing")));
        directory.refresh();
        try {
            assertEquals(503, request(PUBLISH.replace(NAME, "unknown"), "alice", "{}", "ce-type", TYPE).statusCode());
        } finally {
            store.deleteResource(API, KIND, "", "unknown");
            directory.refresh();
        }
        assertNoPublication();
    }

    @Test
    void rejectsQueueFullWithoutAcknowledgementOrNotification() throws Exception {
        doThrow(new IllegalStateException("queue full")).when(transport).send(anyString(), any());
        var reply = request(PUBLISH, "alice", "{}", "ce-type", TYPE);
        assertEquals(503, reply.statusCode());
        assertFalse(reply.body().contains("queue full"));
        verify(transport).send(eq("test"), any());
        verify(notifications, never()).publishEvent(any(), eq("publish"), any(), any());
        assertEquals(0, posts.get());
    }

    @Test
    void ordinaryCustomVerbRetainsItsReplyAndExecutionContext() throws Exception {
        var reply = request("/namespaces/default/Producer/ordinary/send?apiVersion=" + API, "alice",
                "{\"headers\":{\"answer\":\"yes\"},\"body\":{\"value\":3}}");
        assertEquals(200, reply.statusCode());
        assertEquals("yes", reply.headers().firstValue("answer").orElseThrow());
        assertEquals(mapper.readTree("{\"value\":3}"), mapper.readTree(reply.body()));
        verify(notifications).publishEvent(isA(Producer.class), eq("send"), notNull(), notNull());
    }

    private void assertNoPublication() throws Exception {
        verify(transport, never()).send(anyString(), any());
        verify(notifications, never()).publishEvent(any(), eq("publish"), any(), any());
        assertEquals(0, posts.get());
    }
}
