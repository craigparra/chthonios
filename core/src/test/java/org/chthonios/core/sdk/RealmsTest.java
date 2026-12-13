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

class RealmsTest {

    private static final String SECRET = "Basic c2VjcmV0OnNlY3JldA==";

    private final DefaultCamelContext camel = new DefaultCamelContext();
    private final JsonMapper json = JsonMapper.builder().build();
    private final Realms realms = new Realms();
    private final Map<String, Object> received = new HashMap<>();
    private String receivedBody;
    private Object status = "200";
    private String reply = "{}";

    @BeforeEach
    void start() throws Exception {
        camel.addRoutes(new RouteBuilder() {
            @Override
            public void configure() {
                from("direct:realms").process(exchange -> {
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
        realms.setProducer(producer);
        realms.setObjectMapper(json);
        ReflectionTestUtils.setField(realms, "uri", "direct:realms");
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
        Realms.Reply answer = realms.call("partners", "groups", SECRET, Map.of("subject", "Zoë", "l", List.of("a")));

        assertEquals(new Realms.Reply(200, json.readTree(reply)), answer);
        assertEquals("partners", received.get(IAM_REALM));
        assertEquals("groups", received.get(IAM_OPERATION));
        assertEquals(SECRET, received.get(IAM_AUTHORIZATION));
        assertEquals("c-1", received.get(CORRELATION_ID));
        assertEquals(json.readTree("{\"subject\":\"Zoë\",\"l\":[\"a\"]}"), json.readTree(receivedBody));
    }

    @Test
    void whatIsLeftOutIsNotSent() throws Exception {
        realms.call(null, "jwks", null, null);
        assertFalse(received.containsKey(IAM_REALM));
        assertFalse(received.containsKey(IAM_AUTHORIZATION));
        assertEquals("{}", receivedBody);
    }

    @Test
    void aNullParameterIsSentAndNotDropped() throws Exception {
        realms.call(null, "groups", null, Collections.singletonMap("subject", null));
        assertEquals("{\"subject\":null}", receivedBody);
    }

    @Test
    void anEmptyReplyHasNoBody() throws Exception {
        for (String empty : new String[]{"", null}) {
            reply = empty;
            status = "204";
            Realms.Reply answer = realms.call("default", "tokens.revoke", SECRET, Map.of("id", "1"));
            assertEquals(204, answer.status());
            assertNull(answer.body());
        }
    }

    @Test
    void aReplyPrintsOnlyItsStatus() {
        JsonNode body = json.readTree("{\"access_token\":\"eyJsecret\"}");
        assertEquals("Reply[status=200]", new Realms.Reply(200, body).toString());
        assertFalse(realms.toString().contains("eyJ"));
    }

    @Test
    void failuresDoNotQuoteTheMessages() {
        reply = "eyJsecret is not json";
        assertHarmless(assertThrows(IllegalStateException.class,
                () -> realms.call("default", "token", SECRET, Map.of())));
        reply = "{}";
        status = null;
        assertHarmless(assertThrows(IllegalStateException.class,
                () -> realms.call("default", "token", SECRET, Map.of())));
        assertHarmless(assertThrows(IllegalArgumentException.class,
                () -> realms.call("default", "token", SECRET, Map.of("password", new Object() {
                    public String getValue() {
                        throw new IllegalStateException("eyJsecret");
                    }
                }))));
        camel.stop();
        assertHarmless(assertThrows(Exception.class, () -> realms.call("default", "token", SECRET, Map.of())));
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
