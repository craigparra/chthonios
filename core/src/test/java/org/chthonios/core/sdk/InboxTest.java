package org.chthonios.core.sdk;

import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.impl.DefaultCamelContext;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.model.inbox.Notification;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;

import static org.chthonios.core.bus.Headers.*;
import static org.junit.jupiter.api.Assertions.*;

class InboxTest {
    private static final String DIRECT = "direct:PRIVILEGED.QUEUE.SERVICE.INBOX.REQ.V1";
    private static final String ID = "eca90661-1ada-476b-b821-8ea08e3f8c92";
    private final JsonMapper json = JsonMapper.shared();

    @Test void deliveryUsesOneJsonEnvelopeAndOnlyProtocolHeaders() throws Exception {
        var bodies = new ArrayList<String>();
        var headers = new ArrayList<Map<String, Object>>();
        var env = new MockEnvironment();
        env.setActiveProfiles("standalone");
        try (var camel = new DefaultCamelContext()) {
            camel.addRoutes(new RouteBuilder() {
                @Override public void configure() {
                    from(DIRECT).process(exchange -> {
                        var message = exchange.getMessage();
                        headers.add(Map.copyOf(message.getHeaders()));
                        bodies.add(message.getBody(String.class));
                        message.setHeader("x-chth-inbox-status", "200");
                        message.setBody("{\"id\":\"" + ID + "\"}");
                    });
                }
            });
            camel.start();
            var sdk = new Inbox("", new HttpAddresses(env), env, camel.createProducerTemplate());
            var note = new Notification("hello", null, json.readTree("{\"kind\":42}"));
            var result = sdk.deliver("user:Alice", note, Map.of("Authorization", "Bearer synthetic",
                    CORRELATION_ID, "trace", IAM_AUTH_SUBJECT, "forged", CLUSTER_PASSPHRASE, "fake",
                    "CamelHttpUri", "elsewhere"));
            assertEquals(UUID.fromString(ID), result.getBody().id());
            assertEquals(Map.of("x-chth-inbox-status", "200", CORRELATION_ID, "trace"), result.getHeaders());
            assertEquals(Map.of("x-chth-inbox-operation", "deliver", IAM_TOKEN, "synthetic",
                    CORRELATION_ID, "trace"), headers.getFirst());
            assertEquals(json.readTree("""
                    {"target":"user:Alice","message":{"content":"hello","data":{"kind":42}}}
                    """), json.readTree(bodies.getFirst()));
            assertThrows(IllegalArgumentException.class, () -> sdk.deliver("me", note,
                    Map.of("Authorization", "Bearer synthetic", IAM_TOKEN, "second")));
            var previous = ThreadLocalState.headers.get();
            ThreadLocalState.headers.remove();
            try {
                ThreadLocalState.putCorrelationId("trace\r\n");
                assertThrows(IllegalArgumentException.class, () -> sdk.deliver("me", note, Map.of()));
            } finally {
                ThreadLocalState.headers.set(previous);
            }
            assertEquals(1, bodies.size());
        }
    }

    @Test void refusesMismatchedCorrelationAndSuppressesErrorPayloads() throws Exception {
        var env = new MockEnvironment();
        try (var camel = new DefaultCamelContext()) {
            camel.addRoutes(new RouteBuilder() {
                @Override public void configure() {
                    from(DIRECT).process(exchange -> {
                        var message = exchange.getMessage();
                        message.setHeader(INBOX_STATUS, "403");
                        message.setHeader(CORRELATION_ID, "trace");
                        message.setBody("{\"error\":\"private\"}");
                    });
                }
            });
            camel.start();
            var sdk = new Inbox(DIRECT, new HttpAddresses(env), env, camel.createProducerTemplate());
            var request = json.createObjectNode().put("target", "me");
            var reply = sdk.call("list", request, Map.of(CORRELATION_ID, "trace"));
            assertEquals("403", reply.getHeader(INBOX_STATUS));
            assertNull(reply.getBody());
            assertThrows(IllegalStateException.class, () -> sdk.call("list", request, Map.of()));
        }
    }
}
