package org.chthonios.core.sdk;

import com.sun.net.httpserver.HttpServer;
import org.apache.camel.Processor;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.impl.DefaultCamelContext;
import org.chthonios.core.model.notify.DeliveryLine;
import org.chthonios.core.model.notify.GroupTarget;
import org.chthonios.core.model.notify.NotifyContent;
import org.chthonios.core.model.notify.NotifyReport;
import org.chthonios.core.model.notify.NotifyRequest;
import org.chthonios.core.model.notify.RecipientReport;
import org.chthonios.core.model.notify.Skip;
import org.chthonios.core.model.notify.TypeDefinition;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.io.support.ResourcePropertySource;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.chthonios.core.bus.Headers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class NotificationsTest {
    private static final String DIRECT = "direct:PRIVILEGED.QUEUE.SERVICE.NOTIFY.REQ.V1";
    private static final NotifyRequest REQUEST = new NotifyRequest("deploy/failed", "critical",
            new NotifyContent("Deploy failed", Map.of()), List.of("alice"), List.of(new GroupTarget("ops", false)));
    private static final NotifyReport REPORT = new NotifyReport(true, List.of(new RecipientReport("alice", null,
            List.of(new DeliveryLine("sms", "telstra", "accepted", "ref-1", null, false)),
            List.of(new Skip("im", "no-verified-link")), false)), List.of());
    private static final TypeDefinition TYPE = new TypeDefinition(Map.of("critical", List.of("im:slack-ops", "sms")),
            Map.of("critical", Set.of("sms")));
    private final JsonMapper json = JsonMapper.shared();
    private final MockEnvironment env = new MockEnvironment();

    private Object reply(String operation) {
        return "notify".equals(operation) ? REPORT : Map.of("deploy/failed", TYPE);
    }

    @Test void sdkAcrossProfiles() throws Exception {
        var bodies = new ArrayList<String>();
        var headers = new ArrayList<Map<String, Object>>();
        env.setActiveProfiles("standalone");
        try (var camel = new DefaultCamelContext()) {
            camel.addRoutes(new RouteBuilder() {
                @Override public void configure() {
                    from(DIRECT).process(exchange -> {
                        var message = exchange.getMessage();
                        headers.add(Map.copyOf(message.getHeaders()));
                        bodies.add(message.getBody(String.class));
                        String correlation = message.getHeader(CORRELATION_ID, String.class);
                        if (correlation.matches("[0-9]{3}")) {
                            message.setHeader(NOTIFY_STATUS, correlation);
                            message.setBody("{\"error\":\"private\"}");
                        } else {
                            message.setHeader(NOTIFY_STATUS, "200");
                            message.setBody(json.writeValueAsString(reply(message.getHeader(NOTIFY_OPERATION,
                                    String.class))));
                        }
                    });
                }
            });
            camel.start();
            var sdk = new Notifications("", new HttpAddresses(env), env, camel.createProducerTemplate());
            // Only protocol headers leave: forged identity, cluster keys and Camel controls are dropped.
            var caller = Map.of("Authorization", "Bearer synthetic", CORRELATION_ID, "trace",
                    IAM_AUTH_SUBJECT, "forged", CLUSTER_PASSPHRASE, "fake", "CamelHttpUri", "elsewhere");

            var sent = sdk.notify(REQUEST, caller);
            assertEquals(REPORT, sent.getBody());
            assertEquals(Map.of(NOTIFY_STATUS, "200", CORRELATION_ID, "trace"), sent.getHeaders());
            assertEquals(Map.of(NOTIFY_OPERATION, "notify", IAM_TOKEN, "synthetic", CORRELATION_ID, "trace"),
                    headers.getLast());
            assertEquals(json.readTree("{\"type\":\"deploy/failed\",\"severity\":\"critical\",\"content\":{\"text\":"
                    + "\"Deploy failed\",\"extensions\":{}},\"users\":[\"alice\"],\"groups\":[{\"name\":\"ops\","
                    + "\"expand\":false}]}"), json.readTree(bodies.getLast()));

            var raw = Map.of(IAM_TOKEN, "raw");
            assertEquals(Map.of("deploy/failed", TYPE), sdk.types(raw).getBody());
            assertEquals("types", headers.getLast().get(NOTIFY_OPERATION));
            assertEquals(json.readTree("{}"), json.readTree(bodies.getLast()));
            assertEquals(Map.of("deploy/failed", TYPE), sdk.overrideType("deploy/failed", TYPE, raw).getBody());
            assertEquals("overrideType", headers.getLast().get(NOTIFY_OPERATION));
            assertEquals(json.readTree("{\"type\":\"deploy/failed\",\"definition\":{\"defaults\":{\"critical\":"
                    + "[\"im:slack-ops\",\"sms\"]},\"floors\":{\"critical\":[\"sms\"]}}}"), json.readTree(bodies.getLast()));
            assertEquals(Map.of("deploy/failed", TYPE), sdk.clearType("deploy/failed", raw).getBody());
            assertEquals("clearType", headers.getLast().get(NOTIFY_OPERATION));
            assertEquals(json.readTree("{\"type\":\"deploy/failed\"}"), json.readTree(bodies.getLast()));

            // Refusals carry only the status, never the reply body.
            for (String status : List.of("400", "401", "403", "404", "503")) {
                var refused = sdk.notify(REQUEST, Map.of(IAM_TOKEN, "raw", CORRELATION_ID, status));
                assertEquals(Map.of(NOTIFY_STATUS, status, CORRELATION_ID, status), refused.getHeaders());
                assertNull(refused.getBody());
            }
            // A server error may come after sending, so a notification's outcome is unknown; 503 sent nothing.
            for (String status : List.of("500", "502", "504")) {
                var failure = assertThrows(IOException.class, () -> sdk.notify(REQUEST,
                        Map.of(IAM_TOKEN, "raw", CORRELATION_ID, status)), status);
                assertEquals(Notifications.OUTCOME_UNKNOWN, failure.getMessage(), status);
            }
            // Admin operations keep a status-only refusal for a server error.
            assertEquals("500", sdk.types(Map.of(IAM_TOKEN, "raw", CORRELATION_ID, "500")).getHeader(NOTIFY_STATUS));

            // Invalid arguments send nothing.
            int count = bodies.size();
            assertThrows(IllegalArgumentException.class, () -> sdk.notify(null, raw));
            assertThrows(IllegalArgumentException.class, () -> sdk.overrideType("deploy/failed", null, raw));
            assertThrows(IllegalArgumentException.class, () -> sdk.overrideType(" ", TYPE, raw));
            assertThrows(IllegalArgumentException.class, () -> sdk.clearType(null, raw));
            for (var invalid : List.<Map<String, String>>of(Map.of("Authorization", "Bearer one", IAM_TOKEN, "two"),
                    Map.of("Authorization", "Basic one"), Map.of(IAM_TOKEN, "bad\r\n"))) {
                assertThrows(IllegalArgumentException.class, () -> sdk.notify(REQUEST, invalid));
            }
            assertEquals(count, bodies.size());
        }

        // A lost or unusable reply leaves the outcome unknown: never a guessed or empty report.
        try (var camel = new DefaultCamelContext()) {
            camel.addRoutes(new RouteBuilder() {
                @Override public void configure() {
                    errorHandler(noErrorHandler());
                    from(DIRECT).process(exchange -> {
                        var message = exchange.getMessage();
                        String correlation = message.getHeader(CORRELATION_ID, String.class);
                        switch (correlation) {
                            case "lost" -> throw new IllegalStateException("timed out");
                            case "other" -> {
                                message.setHeader(CORRELATION_ID, "elsewhere");
                                message.setHeader(NOTIFY_STATUS, "200");
                            }
                            case "bad" -> message.setHeader(NOTIFY_STATUS, "302");
                            case "none" -> message.removeHeader(NOTIFY_STATUS);
                            default -> message.setHeader(NOTIFY_STATUS, "200");
                        }
                        message.setBody("garbled".equals(correlation) ? "[]" : "null".equals(correlation) ? "null"
                                : json.writeValueAsString(REPORT));
                    });
                }
            });
            camel.start();
            var sdk = new Notifications(DIRECT, new HttpAddresses(env), env, camel.createProducerTemplate());
            assertEquals(REPORT, sdk.notify(REQUEST, Map.of(CORRELATION_ID, "ok")).getBody());
            for (String unknown : List.of("lost", "other", "bad", "none", "garbled", "null")) {
                var failure = assertThrows(IOException.class, () -> sdk.notify(REQUEST, Map.of(CORRELATION_ID, unknown)),
                        unknown);
                assertEquals(Notifications.OUTCOME_UNKNOWN, failure.getMessage(), unknown);
            }
            var lostAdmin = assertThrows(IOException.class, () -> sdk.clearType("deploy/failed",
                    Map.of(CORRELATION_ID, "lost")));
            assertEquals(Notifications.OUTCOME_UNKNOWN, lostAdmin.getMessage());
        }

        // JMS: the request queue with a bounded wait, and an exclusive reply queue when configured.
        for (String profile : List.of("amq", "amq-exclusive-reply-to")) {
            var jms = new MockEnvironment();
            jms.setActiveProfiles(profile);
            jms.setProperty("chthonios.service.replyto.suffix", "test");
            jms.getPropertySources().addLast(new ResourcePropertySource("classpath:application-" + profile + ".properties"));
            var options = endpoint(jms);
            assertTrue(options.getKey().startsWith("jms:queue:PRIVILEGED.QUEUE.SERVICE.NOTIFY.REQ.V1?"), profile);
            assertEquals("900000", options.getValue().get("requestTimeout"), profile);
            if (profile.equals("amq-exclusive-reply-to")) {
                assertEquals("PRIVILEGED.QUEUE.SERVICE.NOTIFY.REP.V1.test", options.getValue().get("replyTo"));
            }
            jms.setProperty("chthonios.service.notify.reply-timeout-ms", "5000");
            assertEquals("5000", endpoint(jms).getValue().get("requestTimeout"), profile);
        }
        for (String profile : List.of("in-memory", "http")) {
            var properties = new ResourcePropertySource("classpath:application-" + profile + ".properties");
            assertEquals("direct:PRIVILEGED.QUEUE.SERVICE.NOTIFY.REQ.V1",
                    properties.getProperty("chthonios.service.notify.queue.uri"), profile);
        }

        // A configuration error is its own failure, raised before anything is sent: never "outcome unknown".
        var misconfigured = new MockEnvironment();
        misconfigured.setActiveProfiles("http");
        misconfigured.getPropertySources().addLast(new ResourcePropertySource("classpath:application-http.properties"));
        misconfigured.setProperty("chthonios.service.notify.queue.uri.sdk", "http://127.0.0.1:8080/notify/elsewhere");
        var unsent = mock(ProducerTemplate.class);
        var badTarget = new Notifications("", new HttpAddresses(misconfigured), misconfigured, unsent);
        var invalid = assertThrows(IllegalArgumentException.class, () -> badTarget.notify(REQUEST, Map.of()));
        assertEquals("Invalid notify target", invalid.getMessage());
        verifyNoInteractions(unsent);

        // HTTP: only the configured peer receives the cluster key and the caller's token, in exactly one attempt.
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var calls = new AtomicInteger();
        var received = new AtomicReference<com.sun.net.httpserver.Headers>();
        var request = new AtomicReference<String>();
        server.createContext("/notify/exchange/notify", exchange -> {
            try (exchange) {
                calls.incrementAndGet();
                received.set(exchange.getRequestHeaders());
                request.set(new String(exchange.getRequestBody().readAllBytes(), UTF_8));
                boolean lost = "lost".equals(exchange.getRequestHeaders().getFirst(CORRELATION_ID));
                exchange.getResponseHeaders().set(CORRELATION_ID, exchange.getRequestHeaders().getFirst(CORRELATION_ID));
                if (!lost) exchange.getResponseHeaders().set(NOTIFY_STATUS, "403");
                byte[] body = "{}".getBytes(UTF_8);
                exchange.sendResponseHeaders(lost ? 502 : 200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        try (var camel = new DefaultCamelContext(); var context = new AnnotationConfigApplicationContext()) {
            var http = new MockEnvironment();
            http.setActiveProfiles("http");
            http.getPropertySources().addLast(new ResourcePropertySource("classpath:application-http.properties"));
            http.setProperty("server.port", "0");
            http.setProperty("chthonios.service.http.url", "http://127.0.0.1:${local.server.port:0}");
            http.setProperty("chthonios.cluster.passphrase", "active,old");
            camel.start();
            context.setEnvironment(http);
            context.register(HttpAddresses.class, MailAddresses.class, ClusterPassphrases.class, Notifications.class);
            context.registerBean(ProducerTemplate.class, () -> camel.createProducerTemplate());
            context.refresh();
            var sdk = context.getBean(Notifications.class);
            http.setProperty("local.server.port", Integer.toString(server.getAddress().getPort()));
            camel.getRegistry().bind("notifyClusterPassphrases", context.getBean("notifyClusterPassphrases"));
            var refused = sdk.notify(REQUEST, Map.of(IAM_TOKEN, "synthetic", CORRELATION_ID, "trace",
                    CLUSTER_PASSPHRASE, "fake", "CamelHttpPath", "/other"));
            assertEquals(Map.of(NOTIFY_STATUS, "403", CORRELATION_ID, "trace"), refused.getHeaders());
            assertNull(refused.getBody());
            assertEquals(1, calls.get());
            assertEquals("active", received.get().getFirst(CLUSTER_PASSPHRASE));
            assertEquals("synthetic", received.get().getFirst(IAM_TOKEN));
            assertEquals("notify", received.get().getFirst(NOTIFY_OPERATION));
            assertEquals("deploy/failed", json.readTree(request.get()).get("type").stringValue());

            // A failed peer is never retried: the notification may already have gone out.
            var lost = assertThrows(IOException.class, () -> sdk.notify(REQUEST, Map.of(IAM_TOKEN, "synthetic",
                    CORRELATION_ID, "lost")));
            assertEquals(Notifications.OUTCOME_UNKNOWN, lost.getMessage());
            assertEquals(2, calls.get());
        } finally {
            server.stop(0);
        }
    }

    private Map.Entry<String, Map<String, String>> endpoint(MockEnvironment profile) throws Exception {
        var producer = mock(ProducerTemplate.class);
        var endpoint = new AtomicReference<String>();
        when(producer.request(anyString(), any(Processor.class))).thenAnswer(call -> {
            endpoint.set(call.getArgument(0));
            throw new IllegalStateException("No network");
        });
        var sdk = new Notifications(profile.getRequiredProperty("chthonios.service.notify.queue.uri.sdk"),
                new HttpAddresses(profile), profile, producer);
        assertThrows(IOException.class, () -> sdk.types(Map.of()));
        return Map.entry(endpoint.get(), HttpAddresses.options(endpoint.get()));
    }
}
