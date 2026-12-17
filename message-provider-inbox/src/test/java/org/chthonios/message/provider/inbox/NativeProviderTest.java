package org.chthonios.message.provider.inbox;

import org.apache.camel.ProducerTemplate;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.impl.DefaultCamelContext;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.sdk.*;
import org.chthonios.message.spi.*;
import org.chthonios.message.transport.inbox.InboxContent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.chthonios.core.bus.Headers.*;
import static org.junit.jupiter.api.Assertions.*;

class NativeProviderTest {
    private static final JsonMapper JSON = JsonMapper.shared();
    private static final String RECEIPT = "865656ae-1454-42e6-99d7-fdbad50eeff5";
    private static final ProviderConfiguration NATIVE = new ProviderConfiguration("native",
            Map.of("realm", "east", "client", "inbox-sender"));
    private static final ProviderContext CONTEXT = new ProviderContext(Map.of(), "trace-1");
    private final DefaultCamelContext camel = new DefaultCamelContext();
    private final AtomicInteger preflightCalls = new AtomicInteger();
    private final AtomicInteger attempts = new AtomicInteger();
    private final List<Map<String, Object>> iamHeaders = new ArrayList<>();
    private final List<JsonNode> grants = new ArrayList<>();
    private final List<Map<String, Object>> inboxHeaders = new ArrayList<>();
    private final List<JsonNode> deliveries = new ArrayList<>();
    private String tokenReply = """
            {"access_token":"synthetic-machine","token_type":"Bearer","expires_in":300}
            """;
    private String inboxStatus = "200";

    @EnableAutoConfiguration
    @Import({Iam.class, Inbox.class, HttpAddresses.class, MailAddresses.class, ClusterPassphrases.class, Plugins.class})
    static class Application {}

    record Plugins(MessageTransport<InboxContent> transport, MessageProviderFactory<InboxContent> factory) {}

    @BeforeEach void start() throws Exception {
        camel.addRoutes(new RouteBuilder() {
            @Override public void configure() {
                errorHandler(noErrorHandler());
                from("direct:iam").process(exchange -> {
                    preflightCalls.incrementAndGet();
                    var request = exchange.getMessage();
                    iamHeaders.add(Map.copyOf(request.getHeaders()));
                    grants.add(JSON.readTree(request.getBody(String.class)));
                    request.setHeaders(Map.of(IAM_STATUS, "200"));
                    request.setBody(tokenReply);
                });
                from("direct:inbox").process(exchange -> {
                    preflightCalls.incrementAndGet();
                    var request = exchange.getMessage();
                    inboxHeaders.add(Map.copyOf(request.getHeaders()));
                    deliveries.add(JSON.readTree(request.getBody(String.class)));
                    if (attempts.incrementAndGet() == 2) throw new SocketTimeoutException("sensitive failure");
                    request.setHeader(INBOX_STATUS, inboxStatus);
                    request.setBody("{\"id\":\"" + RECEIPT + "\"}");
                });
            }
        });
        camel.start();
    }

    @AfterEach void stop() {
        ThreadLocalState.clear();
        camel.stop();
    }

    private ApplicationContextRunner application() {
        return new ApplicationContextRunner().withUserConfiguration(Application.class)
                .withBean(JsonMapper.class, () -> JSON)
                .withBean(ProducerTemplate.class, camel::createProducerTemplate)
                .withPropertyValues("chthonios.service.iam.queue.realms.uri.sdk=direct:iam",
                        "chthonios.service.inbox.queue.uri.sdk=direct:inbox",
                        "chthonios.service.message.inbox-clients[0].realm=east",
                        "chthonios.service.message.inbox-clients[0].id=inbox-sender",
                        "chthonios.service.message.inbox-clients[0].secret=synthetic-secret");
    }

    @Test void machineGrantAtExecutionOnly() {
        application().withPropertyValues("chthonios.service.inbox.audience=https://inbox.example.org",
                        "chthonios.service.message.inbox-clients[0].secret=${FIXTURE_INBOX_SECRET}",
                        "FIXTURE_INBOX_SECRET=synthetic-secret")
                .run(app -> {
                    var plugins = app.getBean(Plugins.class);
                    assertEquals("inbox", plugins.transport.name());
                    assertEquals("inbox", plugins.factory.transport());
                    assertEquals("chthonios", plugins.factory.type());
                    var provider = plugins.factory.create(NATIVE);
                    var fields = Map.of("to", JSON.readTree("[\"user:Alice\",\"operations\"]"),
                            "content", JSON.readTree("\"Hello\""), "subject", JSON.readTree("\"Release\""),
                            "data", JSON.readTree("{\"author\":\"unverified\",\"version\":42}"));
                    var content = plugins.transport.resolve(new MessageContext(fields, "trace-1"));
                    var units = provider.prepare(content, CONTEXT);
                    assertEquals(2, units.size());
                    assertEquals(0, preflightCalls.get());
                    assertNull(units.getFirst().target());

                    var senderToken = "synthetic-gateway-token";
                    ThreadLocalState.headers.get().put(IAM_TOKEN, senderToken);
                    ThreadLocalState.putCorrelationId("wrong-worker-id");
                    var replies = units.stream().map(Delivery::execute).toList();
                    var statuses = replies.stream().map(DeliveryOutcome::status).toList();
                    assertEquals(List.of("accepted","unknown"), statuses);
                    assertEquals(RECEIPT, replies.getFirst().reference());
                    assertNull(replies.getLast().reference());
                    assertEquals(2, attempts.get());
                    assertEquals(2, grants.size());
                    for (var grant : grants) assertEquals(JSON.readTree("""
                            {"grant_type":"client_credentials","scope":"inbox:deliver","resource":"https://inbox.example.org"}
                            """), grant);
                    for (var headers : iamHeaders) assertEquals(Map.of(CORRELATION_ID, "trace-1", IAM_REALM, "east",
                            IAM_AUTHORIZATION, Iam.basic("inbox-sender", "synthetic-secret"), IAM_OPERATION, "token"), headers);
                    for (var outgoing : inboxHeaders) {
                        assertFalse(outgoing.containsValue(senderToken));
                        assertEquals(Map.of(CORRELATION_ID, "trace-1", IAM_TOKEN, "synthetic-machine",
                                INBOX_OPERATION, "deliver"), outgoing);
                    }
                    assertEquals(JSON.readTree("""
                            {"target":"user:Alice","message":{"content":"Hello","subject":"Release",
                              "data":{"author":"unverified","version":42}}}
                            """), deliveries.getFirst());
                    assertEquals("operations", deliveries.getLast().path("target").stringValue());
                });
    }

    @Test void invalidTargetsAndUnsupportedFieldsFailBeforeAnyGrant() {
        application().run(app -> {
            var plugins = app.getBean(Plugins.class);
            var fields = new HashMap<String, JsonNode>();
            fields.put("content", JSON.readTree("\"text\""));
            for (String invalid : List.of("[]", "[null]", "[1]", "[\"operations\",\"user:\"]",
                    "[\"user: Alice\"]", "[\"user:west:Alice\"]", "[\"named:me\"]", "[\"bad/name\"]")) {
                fields.put("to", JSON.readTree(invalid));
                assertThrows(IllegalArgumentException.class,
                        () -> plugins.transport.resolve(new MessageContext(fields, "trace-1")));
            }
            fields.put("to", JSON.readTree("[\"me\"]"));
            for (String key : List.of("attachmentsId", "realm", "author", "source", "client")) {
                fields.put(key, JSON.readTree("\"forged\""));
                assertThrows(IllegalArgumentException.class,
                        () -> plugins.transport.resolve(new MessageContext(fields, "trace-1")));
                fields.remove(key);
            }
            fields.put("content", JSON.valueToTree("a".repeat(65522)));
            assertNotNull(plugins.transport.resolve(new MessageContext(fields, "trace-1")));
            fields.put("subject", JSON.valueToTree("é"));
            assertThrows(IllegalArgumentException.class,
                    () -> plugins.transport.resolve(new MessageContext(fields, "trace-1")));
            assertEquals(0, preflightCalls.get());
        });
    }

    @Test void oneDeliveryPerExactTargetInFirstOccurrenceOrder() {
        application().run(app -> {
            var plugins = app.getBean(Plugins.class);
            var content = plugins.transport.resolve(new MessageContext(Map.of(
                    "to", JSON.readTree("[\"user:Alice\",\"user:Alice\",\"Alice\",\"user:alice\",\"Alice\"]"),
                    "content", JSON.valueToTree("notice")), "trace-1"));
            var units = plugins.factory.create(NATIVE).prepare(content, CONTEXT);
            assertEquals(3, units.size());
            units.forEach(Delivery::execute);
            assertEquals(List.of("user:Alice", "Alice", "user:alice"),
                    deliveries.stream().map(request -> request.path("target").stringValue()).toList());
        });
    }

    @Test void aLiteralDollarAndBraceInACredentialAreNotAPlaceholder() {
        application().withPropertyValues("chthonios.service.message.inbox-clients[0].secret=synthetic${")
                .run(app -> assertNotNull(app.getBean(Plugins.class).factory.create(NATIVE)));
    }

    @Test void aMissingSecretCannotBecomeALiteralPlaceholder() {
        application().withPropertyValues("chthonios.service.message.inbox-clients[0].secret=${SYNTHETIC_MISSING_INBOX_SECRET}")
                .run(app -> {
                    var factory = app.getBean(Plugins.class).factory;
                    assertThrows(IllegalArgumentException.class, () -> factory.create(NATIVE));
                    assertEquals(0, preflightCalls.get());
                });
    }

    @Test void noImplicitCredentialsOrRealmFallback() {
        application().run(app -> {
            var factory = app.getBean(Plugins.class).factory;
            for (var settings : List.of(Map.of("client", "inbox-sender"), Map.of("realm", "east"),
                    Map.of("realm", "west", "client", "inbox-sender"), Map.of("realm", "east", "client", "other"),
                    Map.of("realm", "east", "client", "inbox-sender", "secret", "bad"))) {
                assertThrows(IllegalArgumentException.class,
                        () -> factory.create(new ProviderConfiguration("native", settings)));
            }
            assertEquals(0, preflightCalls.get());
        });
    }

    @Test void invalidGrantPreventsSubmissionAndDeniedTargetFailsOnce() {
        application().run(app -> {
            var plugins = app.getBean(Plugins.class);
            var content = plugins.transport.resolve(new MessageContext(Map.of("to", JSON.readTree("[\"me\"]"),
                    "content", JSON.readTree("\"notice\"")), "trace-1"));
            var provider = plugins.factory.create(NATIVE);
            var valid = tokenReply;
            for (String invalid : List.of("{}", "{\"access_token\":\"secret\",\"token_type\":\"Basic\",\"expires_in\":1}",
                    "{\"access_token\":\" \",\"token_type\":\"Bearer\",\"expires_in\":1}")) {
                tokenReply = invalid;
                assertEquals("failed", provider.prepare(content, CONTEXT).getFirst().execute().status());
            }
            assertEquals(0, attempts.get());
            tokenReply = valid;
            inboxStatus = "403";
            var reply = provider.prepare(content, CONTEXT).getFirst().execute();
            assertEquals("failed", reply.status());
            assertNull(reply.reference());
            assertEquals(1, attempts.get());
            assertEquals("https://service-inbox-v1.dev.chthonios.org", grants.getLast().path("resource").stringValue());
        });
    }
}
