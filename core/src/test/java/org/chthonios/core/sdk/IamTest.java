package org.chthonios.core.sdk;

import org.apache.camel.ProducerTemplate;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.impl.DefaultCamelContext;
import org.chthonios.core.lang.ThreadLocalState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.chthonios.core.bus.Headers.CORRELATION_ID;
import static org.chthonios.core.bus.Headers.IAM_AUTHORIZATION;
import static org.chthonios.core.bus.Headers.IAM_OPERATION;
import static org.chthonios.core.bus.Headers.IAM_REALM;
import static org.chthonios.core.bus.Headers.IAM_STATUS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IamTest {

    private static final String SECRET = "Basic c2VjcmV0OnNlY3JldA==";

    private final DefaultCamelContext camel = new DefaultCamelContext();
    private final JsonMapper json = JsonMapper.builder().build();
    private final Iam iam = new Iam();
    private final Map<String, Object> received = new HashMap<>();
    private String receivedBody;
    private Exception transportFailure;
    private Object status = "200";
    private String reply = "{}";

    @Test
    void basicEncodesWhatOAuthSaysToEncode() {
        String basic = Iam.basic("iac", "a:b%+ü");
        assertTrue(basic.startsWith("Basic "));
        assertEquals("iac:a%3Ab%25%2B%C3%BC",
                new String(Base64.getDecoder().decode(basic.substring(6)), StandardCharsets.UTF_8));
        assertEquals("a%2Bb:secret", new String(Base64.getDecoder().decode(
                Iam.basic("a+b", "secret").substring(6)), StandardCharsets.UTF_8));
    }

    @Test
    void nothingShowsACredential() throws Exception {
        reply = "{\"access_token\":\"eyJsecret\"}";
        Iam.Reply answer = iam.call("default", "token", SECRET, Map.of());
        assertFalse(answer.toString().contains("eyJ"));
        assertFalse(iam.toString().contains(SECRET));
        String bearer = Iam.bearer(answer.body().get("access_token").asString());
        assertEquals("Bearer eyJsecret", bearer);
        status = bearer;
        assertHarmless(assertThrows(IllegalStateException.class,
                () -> iam.call("default", "groups", bearer, Map.of())));
    }

    @BeforeEach
    void start() throws Exception {
        camel.addRoutes(new RouteBuilder() {
            @Override
            public void configure() {
                errorHandler(noErrorHandler());
                from("direct:realms").process(exchange -> {
                    if (transportFailure != null) {
                        exchange.setException(transportFailure);
                        return;
                    }
                    received.putAll(exchange.getMessage().getHeaders());
                    receivedBody = exchange.getMessage().getBody(String.class);
                    exchange.getMessage().removeHeaders("*");
                    exchange.getMessage().setHeader(IAM_STATUS, status);
                    exchange.getMessage().setBody(reply);
                });
            }
        });
        camel.start();
        ProducerTemplate producer = camel.createProducerTemplate();
        iam.setProducer(producer);
        iam.setObjectMapper(json);
        ReflectionTestUtils.setField(iam, "uri", "direct:realms");
    }

    @AfterEach
    void stop() {
        camel.stop();
        ThreadLocalState.clear();
    }

    @Test
    void sendsTheRealmTheOperationTheCredentialsAndTheParameters() throws Exception {
        reply = "{\"subject\":\"Zoë\"}";
        ThreadLocalState.putCorrelationId("c-1");
        Iam.Reply answer = iam.call("partners", "groups", SECRET, Map.of("subject", "Zoë", "l", List.of("a")));

        assertEquals(new Iam.Reply(200, json.readTree(reply)), answer);
        assertEquals("partners", received.get(IAM_REALM));
        assertEquals("groups", received.get(IAM_OPERATION));
        assertEquals(SECRET, received.get(IAM_AUTHORIZATION));
        assertEquals("c-1", received.get(CORRELATION_ID));
        assertEquals(json.readTree("{\"subject\":\"Zoë\",\"l\":[\"a\"]}"), json.readTree(receivedBody));
    }

    @Test
    void explicitCorrelationOverridesWorkerStateWithoutChangingIt() throws Exception {
        ThreadLocalState.putCorrelationId("worker");
        iam.call("east", "token", SECRET, Map.of(), "request");
        assertEquals("request", received.get(CORRELATION_ID));
        assertEquals("worker", ThreadLocalState.getCorrelationId());
        assertThrows(IllegalArgumentException.class,
                () -> iam.call("east", "token", SECRET, Map.of(), "bad\nvalue"));
    }

    @Test
    void whatIsLeftOutIsNotSent() throws Exception {
        iam.call(null, "jwks", null, null);
        assertFalse(received.containsKey(IAM_REALM));
        assertFalse(received.containsKey(IAM_AUTHORIZATION));
        assertEquals("{}", receivedBody);
    }

    @Test
    void aNullParameterIsSentAndNotDropped() throws Exception {
        iam.call(null, "groups", null, Collections.singletonMap("subject", null));
        assertEquals("{\"subject\":null}", receivedBody);
    }

    @Test
    void anEmptyReplyHasNoBody() throws Exception {
        for (String empty : new String[]{"", null}) {
            reply = empty;
            status = "204";
            Iam.Reply answer = iam.call("default", "tokens.revoke", SECRET, Map.of("id", "1"));
            assertEquals(204, answer.status());
            assertNull(answer.body());
        }
    }

    @Test
    void aReplyPrintsOnlyItsStatus() {
        JsonNode body = json.readTree("{\"access_token\":\"eyJsecret\"}");
        assertEquals("Reply[status=200]", new Iam.Reply(200, body).toString());
        assertFalse(iam.toString().contains("eyJ"));
    }

    @Test
    void failuresDoNotQuoteTheMessages() {
        reply = "eyJsecret is not json";
        assertHarmless(assertThrows(IllegalStateException.class,
                () -> iam.call("default", "token", SECRET, Map.of())));
        reply = "{}";
        status = null;
        assertHarmless(assertThrows(IllegalStateException.class,
                () -> iam.call("default", "token", SECRET, Map.of())));
        assertHarmless(assertThrows(IllegalArgumentException.class,
                () -> iam.call("default", "token", SECRET, Map.of("password", new Object() {
                    public String getValue() {
                        throw new IllegalStateException("eyJsecret");
                    }
                }))));
        camel.stop();
        assertHarmless(assertThrows(Exception.class, () -> iam.call("default", "token", SECRET, Map.of())));
    }

    @Test
    void aTransportFailureCannotExposeCredentialsEvenInItsCause() {
        transportFailure = new Exception("Request failed", new IllegalStateException(SECRET));
        IOException failure = assertThrows(IOException.class, () -> iam.call("default", "token", SECRET, Map.of()));
        assertHarmless(failure);
        assertNull(failure.getCause());
    }

    @Test
    void anInterruptedCallKeepsTheInterruptWithoutExposingCredentials() {
        transportFailure = new InterruptedException(SECRET);
        try {
            assertHarmless(assertThrows(InterruptedException.class,
                    () -> iam.call("default", "token", SECRET, Map.of())));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void aPeerReachedOverHttpIsSentTheClusterPassphrase() {
        String uri = "https://iam.example.org/iam/exchange/realms";
        ClusterPassphrases passphrases = new ClusterPassphrases(new MockEnvironment()
                .withProperty("chthonios.service.iam.queue.realms.uri.sdk", uri));
        assertEquals(uri + "?httpClientConfigurer=#bean:clusterPassphrases", passphrases.outboundEndpoint(uri));
    }

    private static void assertHarmless(Throwable thrown) {
        for (Throwable cause = thrown; cause != null; cause = cause.getCause()) {
            String text = String.valueOf(cause);
            assertTrue(!text.contains("eyJ") && !text.contains("c2VjcmV0"), text);
        }
    }
}
