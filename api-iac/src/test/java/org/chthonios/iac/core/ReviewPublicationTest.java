package org.chthonios.iac.core;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import org.apache.activemq.artemis.api.core.SimpleString;
import org.apache.activemq.artemis.core.config.impl.ConfigurationImpl;
import org.apache.activemq.artemis.core.server.embedded.EmbeddedActiveMQ;
import org.apache.activemq.artemis.jms.client.ActiveMQConnectionFactory;
import org.apache.camel.CamelContext;
import org.apache.camel.Exchange;
import org.apache.camel.Processor;
import org.apache.camel.component.file.cluster.FileLockClusterService;
import org.apache.camel.component.jms.JmsComponent;
import org.apache.camel.component.master.MasterComponent;
import org.apache.camel.impl.DefaultCamelContext;
import org.chthonios.core.auth.TokenChecker;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.iac.model.core.*;
import org.chthonios.iac.service.ResourceService;
import org.chthonios.iac.service.operator.PublicationConfigurationOperator;
import org.chthonios.iac.service.operator.ResourcePublicationOperator;
import org.chthonios.iac.service.operator.RuleSessionExecutionOperator;
import org.chthonios.iac.service.publication.PublicationDirectory;
import org.chthonios.iac.service.publication.PublicationRules;
import org.chthonios.iac.service.publication.PublicationSettings;
import org.chthonios.iac.service.publication.ResourcePublications;
import org.chthonios.knative.sdk.Knative;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.util.TestSocketUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.awaitility.Awaitility.await;
import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAC;
import static org.chthonios.iac.model.core.Resource.Annotations.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("system")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1",
        "chthonios.camel.master.enabled=false",
        "chthonios.service.iac.event.topic.uri=seda:review-events?multipleConsumers=true",
        "chthonios.service.iac.event.queue.uri=direct:review-events",
        "chthonios.service.iac.event.queue.uri.params=",
        "chthonios.service.iac.event.queue.uri.sdk.params=",
        "chthonios.service.iac.knative.producer.source=urn:orders",
        "chthonios.service.iac.publication.mode=restricted",
        "chthonios.service.iac.publication.default-destination=orders/workflow",
        "chthonios.service.knative.connections.direct.authorization=Bearer direct",
        "chthonios.service.knative.connections.broker.authorization=Bearer producer",
        "chthonios.service.knative.receiver.enabled=true",
        "chthonios.service.knative.receiver.grants[0].source=urn:reviewer",
        "chthonios.service.knative.receiver.grants[0].authorization=Bearer trigger"
})
@ActiveProfiles("in-memory")
@DirtiesContext
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ReviewPublicationTest {
    private static final String VERSION = "context.chthonios.org/v1";
    private static final String REVIEW = "org.chthonios.context.evidence.review";
    private static final String NAME = "ledger-dependency";
    private static HttpServer direct;
    private static HttpServer broker;

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry properties) throws java.io.IOException {
        direct = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        broker = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int ldap = TestSocketUtils.findAvailableTcpPort();
        properties.add("spring.ldap.embedded.port", () -> ldap);
        properties.add("chthonios.service.knative.connections.direct.url", () -> base(direct.getAddress().getPort()));
        properties.add("chthonios.service.knative.connections.broker.url", () -> base(broker.getAddress().getPort()));
        for (String service : List.of("iam", "iac", "datastore")) {
            properties.add("chthonios.service." + service + ".db.jdbc-url", () ->
                    "jdbc:h2:mem:review-" + service + ";INIT=CREATE SCHEMA IF NOT EXISTS " + service
                            + "\\;SET SCHEMA " + service);
        }
    }

    @LocalServerPort int port;
    @Autowired ObjectMapper mapper;
    @Autowired ConfigurableApplicationContext app;
    @Autowired CamelContext camel;
    @Autowired PublicationDirectory directory;
    @Autowired @Qualifier("resourceService") ResourceService service;
    @MockitoSpyBean TokenChecker tokens;
    private final HttpClient client = HttpClient.newHttpClient();
    private final BlockingQueue<Delivery> deliveries = new LinkedBlockingQueue<>();
    private final BlockingQueue<String> outcomes = new LinkedBlockingQueue<>();
    private final BlockingQueue<Resource> observed = new LinkedBlockingQueue<>();
    private final AtomicInteger completionWrites = new AtomicInteger();
    private volatile AuthenticationDetails principal;
    private volatile long now = System.currentTimeMillis();
    private volatile boolean drop = true;

    private record Delivery(Headers headers, JsonNode data) {
        String header(String name) { return headers.getFirst(name); }
    }

    private static String base(int port) { return "http://127.0.0.1:" + port; }

    private static AuthenticationDetails identity(String name) {
        return new AuthenticationDetails("default", name, List.of("iac"), List.of("iac:write"),
                null, List.of(), Long.MAX_VALUE);
    }

    @BeforeAll
    void start() throws Exception {
        direct.createContext("/", request -> {
            try (request) {
                deliveries.add(new Delivery(request.getRequestHeaders(), mapper.readTree(request.getRequestBody())));
                request.sendResponseHeaders(202, -1);
            }
        });
        direct.start();
        broker.createContext("/", request -> {
            try (request) {
                var headers = request.getRequestHeaders();
                boolean completion = "review.completed".equals(headers.getFirst("ce-type"));
                if (!(completion ? "Bearer reviewer" : "Bearer producer").equals(headers.getFirst("Authorization"))) {
                    request.sendResponseHeaders(403, -1);
                    return;
                }
                var bytes = request.getRequestBody().readAllBytes();
                if (completion && drop) {
                    request.sendResponseHeaders(202, -1);
                    return;
                }
                var forward = post(completion ? base(port) + "/knative/events" : base(direct.getAddress().getPort()),
                        completion ? "trigger" : "subscriber", "application/json", bytes);
                headers.forEach((name, values) -> {
                    if (name.toLowerCase(Locale.ROOT).matches("(ce-|x-chth-).*")) forward.header(name, values.getFirst());
                });
                request.sendResponseHeaders(send(forward).statusCode(), -1);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        broker.start();
        app.getBeanFactory().registerSingleton("observedReviews", observed);
        camel.getRegistry().bind("finishReview", (Processor) exchange -> outcomes.add(complete(exchange)));
    }

    @AfterAll
    void stop() {
        if (broker != null) broker.stop(0);
        if (direct != null) direct.stop(0);
        client.close();
    }

    @AfterEach
    void clearCaller() {
        ThreadLocalState.clear();
    }

    private HttpRequest.Builder post(String url, String token, String type, byte[] bytes) {
        return HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15))
                .header("Authorization", "Bearer " + token).header("Content-Type", type)
                .POST(HttpRequest.BodyPublishers.ofByteArray(bytes));
    }

    private HttpResponse<String> send(HttpRequest.Builder request) throws java.io.IOException, InterruptedException {
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> apply(String user, String yaml) throws Exception {
        return send(post(base(port) + "/resources", user, "application/yaml", yaml.getBytes(StandardCharsets.UTF_8)));
    }

    private void install(String name) throws Exception {
        var yaml = new ClassPathResource("knative/" + name + ".yaml").getContentAsString(StandardCharsets.UTF_8);
        for (String document : yaml.split("(?m)^---\\s*$")) {
            boolean binding = document.contains("kind: ResourcePublicationPolicyBinding");
            if (document.contains("kind: CloudEventDestination") || document.contains("kind: Route")
                    || document.contains("\nkind: ResourcePublicationPolicy\n")) {
                assertEquals(403, apply("delegate", document).statusCode());
            }
            var response = apply(binding ? "delegate" : "platform", document);
            assertEquals(200, response.statusCode(), response.body());
        }
    }

    private Resource statement() throws Exception {
        return (Resource) service.get(VERSION, "orders", "Statement", NAME);
    }

    private String complete(Exchange exchange) throws Exception {
        var message = exchange.getIn();
        if (!"review.completed".equals(message.getHeader("ce-type"))
                || !"urn:reviewer".equals(message.getHeader("ce-source"))) return "ignored";
        if (message.getHeader(IAM_AUTH_DETAILS) != null || message.getHeader("Authorization") != null) return "leak";
        var local = principal;
        if (local == null) return "unprovisioned";
        var outer = ThreadLocalState.headers.get();
        try {
            ThreadLocalState.headers.set(new HashMap<>());
            var ctx = new ResourceEventContext();
            ctx.setAuthenticationDetails(local);
            service.withContext(ctx);
            var data = mapper.readTree(message.getBody(String.class));
            var current = statement();
            if (!"Pending".equals(get(current, "reviewState"))) return "closed";
            String review = data.path("reviewId").asString(null);
            if (review == null || !review.equals(get(current, "reviewId"))) return "wrong review";
            if (now >= Long.parseLong(getString(current, "expires"))) return "expired";
            // Keep the revision we checked. annotate() would reload and could overwrite a newer review.
            add(current, "reviewState", "Completed");
            service.update(current);
            completionWrites.incrementAndGet();
            return "completed";
        } catch (UnauthorisedAccessException denied) {
            return "denied";
        } finally {
            ThreadLocalState.headers.set(outer);
        }
    }

    private void deliver(String review, String outcome) throws Exception {
        var request = post(base(broker.getAddress().getPort()), "reviewer", "application/json", mapper.writeValueAsBytes(
                Map.of("reviewId", review, "principal", "platform")))
                .headers("ce-specversion", "1.0", "ce-id", "completion-1", "ce-source", "urn:reviewer",
                        "ce-type", "review.completed", "ce-cid", "cid");
        assertEquals(202, send(request).statusCode());
        if (outcome != null) assertEquals(outcome, outcomes.poll(5, TimeUnit.SECONDS));
    }

    private void assertConfigurationCannotMove(JdbcTemplate jdbc) throws Exception {
        var context = new ResourceEventContext();
        context.setAuthenticationDetails(identity("delegate"));
        service.withContext(context);
        var query = """
                select id, namespace, kind, name from resources
                where api_version = 'iac.chthonios.org/v1' and kind in
                ('cloudeventdestination', 'resourcepublicationpolicy', 'resourcepublicationpolicybinding')
                order by id
                """;
        var stored = jdbc.queryForList(query);
        var event = Event.normal("request");
        event.setMetadata(new ResourceMetadata("request", "orders"));
        var routing = Map.of(new DestinationRef("orders", "audit"), "direct");
        assertEquals(routing, directory.select(event, "create"));
        for (String kind : List.of("CloudEventDestination", "resource-publication-policies",
                "resource-publication-policy-bindings")) {
            String namespace = kind.equals("resource-publication-policies") ? "" : "orders";
            String name = kind.equals("CloudEventDestination") ? "audit" : "review";
            var denied = assertThrows(Exception.class, () -> service.move("iac.chthonios.org/v1",
                    namespace, kind, name, "orders", "redirected"));
            assertEquals(stored, jdbc.queryForList(query));
            assertInstanceOf(BadRequestException.class, denied);
        }
        directory.refresh();
        assertEquals(routing, directory.select(event, "create"));
        ThreadLocalState.clear();
    }

    @Test
    void reviewSurvivesDroppedDelivery(
            @Autowired @Qualifier(JDBC_TEMPLATE_IAC) JdbcTemplate jdbc) throws Exception {
        for (var user : List.of("platform", "author", "delegate")) {
            doReturn(identity(user)).when(tokens).check(user);
        }
        install("restricted-rbac");
        install("review");
        await().atMost(Duration.ofSeconds(15)).until(() -> camel.getRoute("review-completion") != null);
        var sessions = (Map<?, ?>) ReflectionTestUtils.getField(app.getBean(RuleSessionExecutionOperator.class), "sessions");
        await().atMost(Duration.ofSeconds(15)).until(() -> sessions.containsKey("orders/review"));
        directory.refresh();
        assertConfigurationCannotMove(jdbc);
        var reply = apply("author", """
                apiVersion: iac.chthonios.org/v1
                kind: Event
                metadata: {namespace: orders, name: request}
                spec: {type: Normal, note: Review, time: 1, reason: ReviewRequested, context: {statement: ledger-dependency}}
                """);
        assertEquals(200, reply.statusCode(), reply.body());
        Map<String, Delivery> sent = new HashMap<>();
        for (int index = 0; index < 3; index++) {
            var delivery = deliveries.poll(10, TimeUnit.SECONDS);
            assertNotNull(delivery, sent.keySet().toString());
            assertEquals("1.0", delivery.header("ce-specversion"));
            assertEquals("urn:orders", delivery.header("ce-source"));
            assertNotNull(delivery.header("ce-id"));
            assertNotNull(delivery.header("ce-cid"));
            assertEquals(delivery.header("ce-cid"), delivery.header(CORRELATION_ID));
            assertEquals("application/json", delivery.header("Content-Type"));
            assertEquals("orders", delivery.data().at("/metadata/namespace").asString());
            assertNull(delivery.header(IAM_AUTH_DETAILS));
            assertNull(sent.put(delivery.header("ce-type"), delivery));
        }
        var event = sent.get("org.chthonios.iac.v1.Event");
        var change = sent.get("org.chthonios.context.v1.Statement");
        var review = sent.get(REVIEW);
        assertEquals("create", event.header("ce-verb"));
        assertEquals("Event", event.data().path("kind").asString());
        assertEquals("iac.chthonios.org/v1", event.data().path("apiVersion").asString());
        assertEquals("request", event.data().at("/metadata/name").asString());
        assertEquals("update", review.header("ce-verb"));
        assertEquals("Statement", review.data().path("kind").asString());
        assertEquals(VERSION, review.data().path("apiVersion").asString());
        assertEquals(NAME, review.data().at("/metadata/name").asString());
        assertEquals(change.header("ce-id"), change.header(IAC_EVENT_ID));
        assertEquals(event.header("ce-id"), event.header(IAC_EVENT_ID));
        assertEquals("Bearer direct", event.header("Authorization"));
        assertEquals("update", change.header("ce-verb"));
        assertEquals("Bearer direct", change.header("Authorization"));
        assertEquals("Bearer subscriber", review.header("Authorization"));
        assertEquals(change.header("ce-id"), review.header("x-chth-causation-id"));
        assertNotEquals(change.header("ce-id"), review.header("ce-id"));
        assertEquals(change.header("ce-cid"), review.header("ce-cid"));
        assertEquals(change.data(), review.data());

        var ctx = new ResourceEventContext();
        ctx.setAuthenticationDetails(identity("author"));
        service.withContext(ctx);
        var pending = statement();
        var id = getString(pending, "reviewId");
        assertEquals(event.header("ce-id"), id);
        assertEquals(mapper.valueToTree(pending), review.data());
        assertEquals(2, get(pending, REVISION));
        var before = jdbc.queryForObject("select count(*) from resources", Integer.class);
        deliver(id, null);
        String stateAfterDrop = getString(statement(), "reviewState");
        assertEquals("Pending", stateAfterDrop);
        drop = false;
        deliver(id, "unprovisioned");
        principal = identity("delegate");
        deliver(id, "denied");
        principal = identity("client:completion");
        deliver("another", "wrong review");
        now = Long.MAX_VALUE;
        deliver(id, "expired");
        assertEquals(get(pending, REVISION), get(statement(), REVISION));
        assertEquals(before, jdbc.queryForObject("select count(*) from resources", Integer.class));
        assertTrue(deliveries.isEmpty());
        assertTrue(observed.isEmpty());
        // A later edit while still Pending must not send another explicit review.
        service.annotate(pending, "note", "still pending");
        var edit = deliveries.poll(5, TimeUnit.SECONDS);
        assertNotNull(edit);
        assertEquals("org.chthonios.context.v1.Statement", edit.header("ce-type"));
        assertEquals(3, edit.data().at("/metadata/annotations/iac.chthonios.org~1revision").asInt());
        now = System.currentTimeMillis();
        deliver(id, "completed");
        deliver(id, "closed");
        var completed = observed.poll(5, TimeUnit.SECONDS);
        assertNotNull(completed);
        String finalState = getString(statement(), "reviewState");
        assertEquals("Completed", finalState);
        assertEquals(1, completionWrites.get());
        assertEquals(4, get(statement(), REVISION));
        assertEquals(get(statement(), REVISION), get(completed, REVISION));
        assertEquals("client:completion", get(completed, MODIFIED_BY));
        var update = deliveries.poll(5, TimeUnit.SECONDS);
        assertNotNull(update);
        assertEquals("org.chthonios.context.v1.Statement", update.header("ce-type"));
        assertEquals("Completed", update.data().at("/metadata/annotations/reviewState").asString());
        assertNull(deliveries.poll(500, TimeUnit.MILLISECONDS));
    }

    private static final String TOPIC = "jms:topic:TEST.REVIEW";

    // The two nodes use the real master endpoint, cluster view, directory and JMS consumer.
    // Isolate their empty configuration tables and record the final handoff for each node.
    private final class Candidate implements AutoCloseable {
        final DefaultCamelContext node = new DefaultCamelContext();
        final FileLockClusterService election = new FileLockClusterService();
        final PublicationSettings settings = new PublicationSettings();
        final JdbcTemplate config = mock(JdbcTemplate.class);
        final Knative sender = mock(Knative.class);
        final PublicationDirectory snapshot = new PublicationDirectory(settings, app.getBean(PublicationRules.class),
                Optional.of(name -> true), config, null);
        final PublicationConfigurationOperator listener = new PublicationConfigurationOperator(null, snapshot, settings);

        void start(String id, Path root, ActiveMQConnectionFactory connection) throws Exception {
            settings.setDefaultConnection("original");
            election.setId(id);
            election.setRoot(root.toString());
            election.setAcquireLockDelay(10, TimeUnit.MILLISECONDS);
            election.setAcquireLockInterval(100, TimeUnit.MILLISECONDS);
            node.addService(election);
            var master = new MasterComponent(node);
            master.setService(election);
            node.addComponent("master", master);
            node.addComponent("jms", JmsComponent.jmsComponent(connection));
            var watcher = new ResourcePublicationOperator(snapshot, app.getBean(ResourcePublications.class), sender);
            app.getAutowireCapableBeanFactory().autowireBean(watcher);
            ReflectionTestUtils.setField(watcher, "eventsTopicUri", TOPIC);
            ReflectionTestUtils.setField(watcher, "masterEnabled", true);
            ReflectionTestUtils.setField(listener, "masterEnabled", true);
            ReflectionTestUtils.setField(listener, "application", "iac");
            ReflectionTestUtils.setField(listener, "cluster", election);
            node.getRegistry().bind("resourcePublicationOperator", watcher);
            node.addRoutes(watcher);
            node.start();
            listener.startDirectory();
        }

        void expectLeader(EmbeddedActiveMQ server, String connection) {
            await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
                var probe = Event.normal("review");
                probe.setMetadata(new ResourceMetadata("request", "orders"));
                assertTrue(snapshot.select(probe, "create").containsValue(connection));
                var bindings = server.getActiveMQServer().bindingQuery(SimpleString.of("TEST.REVIEW"));
                assertEquals(1, bindings.getQueueNames().size());
            });
        }

        void publish(String id) throws Exception {
            var event = Event.normal("review");
            event.setMetadata(new ResourceMetadata("request", "orders"));
            try (var producer = node.createProducerTemplate()) {
                producer.sendBodyAndHeaders(TOPIC, mapper.writeValueAsString(event), Map.of(
                        IAC_EVENT_ID, id, IAC_EVENT_TIMESTAMP, "123", IAC_EVENT_VERB, "create",
                        IAC_EVENT_API_VERSION, event.getApiVersion(), IAC_EVENT_KIND, event.getKind()));
            }
        }

        @Override public void close() throws Exception {
            listener.stopDirectory();
            node.close();
        }
    }

    @Test
    void sharedTopicHasOneSubscriberAndRefreshesOnTakeover(@TempDir Path root) throws Exception {
        String address = "vm://" + ThreadLocalRandom.current().nextInt(1000, Integer.MAX_VALUE);
        var server = new EmbeddedActiveMQ().setConfiguration(new ConfigurationImpl().setPersistenceEnabled(false)
                .setSecurityEnabled(false).setJMXManagementEnabled(false).addAcceptorConfiguration("review", address));
        server.start();
        try (var connection = new ActiveMQConnectionFactory(address); var follower = new Candidate()) {
            try (var leader = new Candidate()) {
                leader.start("one", root, connection);
                leader.expectLeader(server, "original");
                follower.start("two", root, connection);
                leader.expectLeader(server, "original");
                leader.publish("first");
                verify(leader.sender, timeout(5000)).send(eq("original"), argThat(p -> "first".equals(p.id())));
                verifyNoInteractions(follower.sender);
                clearInvocations(follower.config);
                follower.settings.setDefaultConnection("fresh");
            }
            follower.expectLeader(server, "fresh");
            verify(follower.config, atLeastOnce()).queryForList(anyString());
            follower.publish("second");
            verify(follower.sender, timeout(5000)).send(eq("fresh"), argThat(p -> "second".equals(p.id())));
        } finally {
            server.stop();
        }
    }
}
