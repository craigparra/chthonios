package org.chthonios.iam.realm.bus;

import jakarta.jms.ConnectionFactory;
import jakarta.jms.DeliveryMode;
import jakarta.jms.MapMessage;
import jakarta.jms.Message;
import jakarta.jms.Session;
import org.apache.camel.CamelContext;
import org.apache.camel.Exchange;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.component.jms.DefaultJmsKeyFormatStrategy;
import org.chthonios.iam.conf.SwitchableSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jms.core.JmsTemplate;
import org.springframework.jms.core.MessageCreator;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

import static org.chthonios.core.bus.Headers.CLUSTER_PASSPHRASE;
import static org.chthonios.core.bus.Headers.CORRELATION_ID;
import static org.chthonios.core.bus.Headers.IAM_AUTHORIZATION;
import static org.chthonios.core.bus.Headers.IAM_OPERATION;
import static org.chthonios.core.bus.Headers.IAM_REALM;
import static org.chthonios.core.bus.Headers.IAM_STATUS;
import static org.chthonios.core.conf.Properties.IAM_QUEUE_URI_REALMS;
import static org.chthonios.core.conf.Properties.IAM_QUEUE_URI_REALMS_SDK;
import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.chthonios.iam.realm.oauth.OAuthCalls.IAC;
import static org.chthonios.iam.realm.oauth.OAuthCalls.basic;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Sends messages as they travel on the queue, including ones the client would not make. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "chthonios.cluster.passphrase=peer")
@ActiveProfiles({PROFILE_IN_MEMORY, "realms"})
@DirtiesContext
class RealmRoutesTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> ADDED_ON_RECEIPT = Set.of("CamelMessageTimestamp", "CamelJMSDestinationProduced");
    private static final String PAT = "{\"name\":\"ci\",\"audience\":[\"" + IAC + "\"]";
    private static final String SIGN_IN = "{\"grant_type\":\"client_credentials\"}";

    private record Reply(int status, String text, Map<String, Object> headers) {
        JsonNode body() {
            return JSON.readTree(text);
        }

        void refused(int expected, String error) {
            assertEquals(expected, status, text);
            assertEquals(error, body().get("error").asString());
            assertEquals(Set.of("error", "error_description"), Set.copyOf(body().propertyNames()));
        }
    }

    @Autowired
    private ProducerTemplate producer;
    @Autowired
    private SwitchableSource switchable;
    @Autowired
    private CamelContext camel;
    @Autowired
    private ConnectionFactory connections;
    @Value(IAM_QUEUE_URI_REALMS_SDK)
    private String queue;
    @Value(IAM_QUEUE_URI_REALMS)
    private String consumed;
    @Value("${local.server.port}")
    private int port;

    @AfterEach
    void restore() {
        switchable.fault(null);
        switchable.available(true);
    }

    private Reply send(Map<String, ?> headers, Object body) {
        Exchange exchange = producer.request(queue, request -> {
            request.getMessage().getHeaders().putAll(headers);
            request.getMessage().setBody(body);
        });
        assertNull(exchange.getException());
        Map<String, Object> received = exchange.getMessage().getHeaders().entrySet().stream()
                .filter(header -> header.getValue() != null && !header.getKey().startsWith("JMS")
                        && !ADDED_ON_RECEIPT.contains(header.getKey()))
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        return new Reply(Integer.parseInt((String) received.get(IAM_STATUS)),
                exchange.getMessage().getBody(String.class), received);
    }

    private Reply send(String operation, String authorization, Object body) {
        Map<String, Object> headers = new HashMap<>(Map.of(IAM_OPERATION, operation, CORRELATION_ID, "c-1"));
        if (authorization != null) {
            headers.put(IAM_AUTHORIZATION, authorization);
        }
        return send(headers, body);
    }

    private Reply admin(String operation, String authorization, String body) {
        return send(Map.of(IAM_OPERATION, operation, IAM_REALM, "staff", IAM_AUTHORIZATION, authorization), body);
    }

    private String bob() {
        return "Bearer " + send("token", basic("bob", "bobspassword"), SIGN_IN).body().get("access_token").asString();
    }

    @Test
    void browserSecretsNeverReturnInBrokerErrorsOrHeaders() {
        var reply = send("browser.complete", basic("viewer", "viewer-secret"),
                "{\"state\":\"private-state\",\"code\":\"private-code\",\"binding\":\"private-binding\"}");
        reply.refused(400, "invalid_request");
        assertFalse(reply.text().contains("private"));
        assertEquals(Map.of(IAM_STATUS, "400", CORRELATION_ID, "c-1"), reply.headers());
    }

    @Test
    void theReplyCarriesOnlyTheStatusAndTheCorrelationId() {
        Reply reply = send("token", basic("bob", "bobspassword"), SIGN_IN);
        assertEquals(Map.of(IAM_STATUS, "200", CORRELATION_ID, "c-1"), reply.headers());
        Reply made = send(Map.of(IAM_OPERATION, "jwks"), null);
        assertEquals(200, made.status());
        assertNotNull(made.headers().get(CORRELATION_ID));
    }

    /** A broker writes a persistent message to its disk, and a reply may hold a token or a secret. */
    @Test
    void theBrokerDoesNotStoreAReply() {
        Exchange reply = producer.request(queue, request -> {
            request.getMessage().setHeader(IAM_OPERATION, "jwks");
            request.getMessage().setBody("{}");
        });
        assertEquals("200", reply.getMessage().getHeader(IAM_STATUS));
        assertEquals(DeliveryMode.NON_PERSISTENT, reply.getMessage().getHeader("JMSDeliveryMode"));
    }

    /** {@link RealmMessageApi} sends a peer's message to the address the consumer reads, options included. */
    @Test
    void aRequestToTheConsumersAddressIsSentAsTheSdkSendsIt() throws Exception {
        List<Map<String, Object>> received = new CopyOnWriteArrayList<>();
        String name = "INTERNAL.QUEUE.SERVICE.IAM.REALMS.REQ.V1";
        assertTrue(queue.contains(name) && consumed.contains(name));
        camel.addRoutes(new RouteBuilder() {
            @Override
            public void configure() {
                from("jms:queue:TEST.REALMS").id("sent").process(exchange ->
                        received.add(new HashMap<>(exchange.getMessage().getHeaders()))).setBody(constant("{}"));
            }
        });
        for (String uri : List.of(queue, consumed)) {
            assertNull(producer.request(uri.replace(name, "TEST.REALMS"), request ->
                    request.getMessage().setBody("{}")).getException());
        }
        assertEquals(2, received.size());
        for (Map<String, Object> request : received) {
            assertEquals(DeliveryMode.PERSISTENT, request.get("JMSDeliveryMode"));
            assertEquals(4, request.get("JMSPriority"));
            long life = (long) request.get("JMSExpiration") - (long) request.get("JMSTimestamp");
            assertEquals(20_000, life, 1_000);
        }
    }

    @Test
    void aMessageThatHoldsNoTextIsA400() throws Exception {
        JmsTemplate jms = new JmsTemplate(connections);
        jms.setReceiveTimeout(20_000);
        for (MessageCreator creator : List.<MessageCreator>of(session -> session.createObjectMessage("{}"),
                session -> session.createObjectMessage(new ArrayList<>(List.of("x"))),
                Session::createMapMessage, session -> {
                    MapMessage map = session.createMapMessage();
                    map.setString("subject", "bob");
                    return map;
                })) {
            Message reply = jms.sendAndReceive("INTERNAL.QUEUE.SERVICE.IAM.REALMS.REQ.V1", session -> {
                Message message = creator.createMessage(session);
                message.setStringProperty(new DefaultJmsKeyFormatStrategy().encodeKey(IAM_OPERATION), "jwks");
                return message;
            });
            assertNotNull(reply);
            assertEquals("400", reply.getStringProperty(new DefaultJmsKeyFormatStrategy().encodeKey(IAM_STATUS)));
            assertEquals("invalid_request", JSON.readTree(reply.getBody(String.class)).get("error").asString());
        }
    }

    @Test
    void anEmptyReplyHasAnEmptyBody() {
        Reply reply = send("revoke", basic("viewer", "viewer-secret"), "{\"token\":\"junk\"}");
        assertEquals(200, reply.status());
        assertTrue(reply.text() == null || reply.text().isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"auth", "TOKEN", "token ", "/oauth2/token", "admin.users", ""})
    void nothingElseCanBeCalled(String operation) {
        send(operation, null, "{}").refused(400, "invalid_request");
        send(Map.of(), "{}").refused(400, "invalid_request");
    }

    @ParameterizedTest
    @ValueSource(strings = {"not json", "{", "[]", "null", "\"x\"", "5", "{} {}",
            "{\"grant_type\":\"client_credentials\",\"grant_type\":\"client_credentials\"}"})
    void theBodyMustBeOneObject(String body) {
        send("token", basic("bob", "bobspassword"), body).refused(400, "invalid_request");
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "{}", "{\"a\":1}", "5", "1.5", "true", "[]", "[1]", "[null]", "[\"bob\",null]",
            "[[\"bob\"]]", "\"\\ud800\""})
    void formAndQueryFieldsMustBeTextOrTexts(String value) {
        send("groups", bob(), "{\"subject\":" + value + "}").refused(400, "invalid_request");
        send("token", basic("bob", "bobspassword"),
                "{\"grant_type\":\"client_credentials\",\"colour\":" + value + "}").refused(400, "invalid_request");
    }

    @Test
    void jsonReachesTheStrictReaderAsItWasSent() {
        String bob = bob();
        long expires = System.currentTimeMillis() + 86_400_000;
        assertEquals(201, send("tokens.issue", bob, PAT + ",\"expires\":" + expires + "}").status());
        for (String expiry : List.of(expires + ".0", "\"" + expires + "\"", "1e400", "99999999999999999999999")) {
            send("tokens.issue", bob, PAT + ",\"expires\":" + expiry + "}").refused(400, "invalid_request");
        }
        Reply bytes = send("groups", bob, "{\"subject\":\"bob\"}".getBytes(StandardCharsets.UTF_8));
        assertEquals(200, bytes.status());
    }

    @Test
    void noOtherHeaderSaysWhoTheCallerIs() {
        String bob = bob();
        for (String header : List.of("Authorization", "authorization", "x-chth-iam-token", "x-chth-iam-auth-subject",
                "X-Forwarded-User", "REMOTE_USER", "Cookie")) {
            send(Map.of(IAM_OPERATION, "groups", header, bob), "{}").refused(401, "invalid_token");
        }
        Reply reply = send(Map.of(IAM_OPERATION, "groups", IAM_AUTHORIZATION, bob, "CamelHttpMethod", "DELETE",
                "CamelHttpPath", "/realms/default/tokens", "X-HTTP-Method-Override", "DELETE", "Host", "evil.example"),
                "{}");
        assertEquals("bob", reply.body().get("subject").asString());
    }

    @Test
    void aRouteThatFailsRepliesWithA500() {
        for (String realm : List.of("staff", "hunter2/\nx")) {
            Map<String, Object> headers = Map.of(IAM_OPERATION, "jwks", CORRELATION_ID, 5, IAM_AUTHORIZATION,
                    "Basic x", IAM_REALM, realm);
            try (AllLogs logs = new AllLogs()) {
                Reply reply = send(headers, "{\"password\":\"hunter2\"}");
                reply.refused(500, "server_error");
                assertEquals(Set.of(IAM_STATUS, CORRELATION_ID), reply.headers().keySet());
                assertFalse(logs.text().contains("hunter2"), logs.text());
                assertTrue(logs.text().contains("ERROR Answered 500 to jwks in realm "
                        + (realm.equals("staff") ? realm : "(not valid)") + ", " + CORRELATION_ID + " 5: "), logs.text());
            }
        }
    }

    @Test
    void anOutageAndAFaultAreTheSameAsOverHttp() {
        Map<String, Object> headers = Map.of(IAM_OPERATION, "token", IAM_REALM, "flaky", IAM_AUTHORIZATION,
                basic("dora", "dorapass"));
        try (AllLogs logs = new AllLogs()) {
            switchable.available(false);
            send(headers, SIGN_IN).refused(503, "temporarily_unavailable");
            switchable.fault(new IllegalStateException("broken"));
            send(headers, SIGN_IN).refused(500, "server_error");
            assertTrue(logs.text().contains("Answered 500 for realm 'flaky'"), logs.text());
        }
    }

    @Test
    void nothingSecretIsLoggedOrSentBack() {
        String password = basic("bob", "bobspassword");
        try (AllLogs logs = new AllLogs()) {
            String bob = bob();
            String pat = send("tokens.issue", bob, PAT + "}").body().get("token").asString();
            Reply client = send(Map.of(IAM_OPERATION, "token"), "{\"grant_type\":\"client_credentials\","
                    + "\"client_id\":\"viewer\",\"client_secret\":\"viewer-secret\"}");
            String issued = client.body().get("access_token").asString();
            String head = "Bearer " + send(Map.of(IAM_OPERATION, "token", IAM_REALM, "staff", IAM_AUTHORIZATION,
                    basic("head", "filepass")), SIGN_IN).body().get("access_token").asString();
            assertEquals(201, admin("admin.users.put", head,
                    "{\"username\":\"secretive\",\"password\":\"correct horse\"}").status());
            assertEquals(201, admin("admin.clients.put", head, "{\"clientId\":\"secretive\",\"audiences\":[\"" + IAC
                    + "\"],\"scopes\":[\"iac:read\"]}").status());
            Reply secret = admin("admin.clients.secret", head, "{\"clientId\":\"secretive\"}");
            String made = secret.body().get("secret").asString();
            assertEquals(204, admin("admin.users.delete", head, "{\"username\":\"secretive\"}").status());
            assertEquals(204, admin("admin.clients.delete", head, "{\"clientId\":\"secretive\"}").status());
            List<Reply> refusals = List.of(
                    send("introspect", basic("viewer", "wrong-secret"), "{\"token\":\"" + pat + "\"}"),
                    send("no-such", bob, "{\"password\":\"hunter2\"}"),
                    send("token", password, "{\"password\":\"hunter2\""),
                    send("token", password, "{\"grant_type\":\"hunter2\"}"),
                    send("admin.users.put", bob, "{\"username\":\"x\",\"password\":\"hunter2\"}"),
                    send(Map.of(IAM_OPERATION, "groups", IAM_REALM, "hunter2/", IAM_AUTHORIZATION, bob), "{}"),
                    send(Map.of(IAM_OPERATION, "hunter2", IAM_AUTHORIZATION, bob), "{}"));

            String said = logs.text();
            assertTrue(said.contains("RealmRoutes"), said);
            assertTrue(said.contains("tokens.issue") && said.contains("201") && said.contains("c-1"), said);
            String sentBack = refusals.stream().map(Reply::toString).collect(Collectors.joining());
            for (String hidden : List.of("correct horse", made, head.substring(7), password.substring(6), "bobspassword", bob.substring(7), pat,
                    "viewer-secret", issued, "wrong-secret", basic("viewer", "wrong-secret").substring(6),
                    "hunter2")) {
                assertFalse(said.contains(hidden), () -> said.lines().filter(line -> line.contains(hidden))
                        .collect(Collectors.joining("\n")));
                assertFalse(sentBack.contains(hidden), sentBack);
            }
        }
    }

    @Test
    void aClusterPeerMayPostTheMessageInstead() {
        RestClient http = RestClient.builder().baseUrl("http://localhost:" + port + "/exchange/realms")
                .requestFactory(new JdkClientHttpRequestFactory()).build();
        for (String passphrase : new String[]{null, "wrong", "peer"}) {
            RestClient.RequestBodySpec request = http.post().contentType(MediaType.APPLICATION_JSON)
                    .header(IAM_OPERATION, "token").header(IAM_AUTHORIZATION, basic("bob", "bobspassword"));
            if (passphrase != null) {
                request.header(CLUSTER_PASSPHRASE, passphrase);
            }
            request.body(SIGN_IN).exchange((sent, response) -> {
                String body = new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8);
                if ("peer".equals(passphrase)) {
                    assertEquals(200, response.getStatusCode().value());
                    assertEquals("200", response.getHeaders().getFirst(IAM_STATUS));
                    assertEquals("Bearer", JSON.readTree(body).get("token_type").asString());
                } else {
                    assertEquals(401, response.getStatusCode().value());
                    assertNull(response.getHeaders().getFirst(IAM_STATUS));
                    assertEquals("", body);
                }
                assertNull(response.getHeaders().getFirst(IAM_AUTHORIZATION));
                return null;
            });
        }
    }
}
