package org.chthonios.message.api;

import org.apache.camel.ProducerTemplate;
import org.chthonios.core.model.message.DeliveryReport;
import org.chthonios.core.sdk.Iam;
import org.chthonios.core.sdk.Messages;
import org.chthonios.message.Application;
import org.chthonios.message.bus.MessageRoutes;
import org.chthonios.message.conf.MessageSecurity.SendAudit;
import org.chthonios.message.spi.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.context.event.EventListener;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.TestSocketUtils;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.chthonios.core.bus.Headers.*;
import static org.junit.jupiter.api.Assertions.*;

@Isolated
@ExtendWith(OutputCaptureExtension.class)
class MessageApiTest {
    private static final String QUEUE = "direct:PRIVILEGED.QUEUE.SERVICE.MESSAGE.REQ.V1";
    private static final String SEND = "/message/send";
    private static final String PEER = "/message/exchange/message";
    private static final String TOKEN = "pat-granted";
    private static final String BCC = "hidden@example.org";
    private static final String BODY = "\"private-content\"";
    private static final String KEY = "private-key";
    private static final String ID = "opaque-42";
    private static final String SELECT = "x-chth-message-transports";
    private static final String JSON = "application/json";
    private static final JsonMapper MAPPER = JsonMapper.shared();
    @TempDir Path home;
    private final int port = TestSocketUtils.findAvailableTcpPort();
    private final String origin = "http://127.0.0.1:" + port;

    // Keep the real security chains, Camel boundaries, planner and executor. Replace IAM and the external effect.
    static class Fixtures {
        @Bean @Primary Iam localIam() {
            return new Iam() {
                @Override public Reply call(String realm, String op, String auth, Map<String, ?> parameters) {
                    if (!realm.equals("test")) return new Reply(200, MAPPER.createObjectNode().put("active", false));
                    assertEquals("introspect", op);
                    assertTrue(Iam.basic("reader", "secret").equals(auth));
                    String token = (String) parameters.get("token");
                    return new Reply(200, MAPPER.createObjectNode()
                            .put("active", Set.of(TOKEN, "pat-other", "pat-read").contains(token))
                            .put("sub", "verified").put("exp", System.currentTimeMillis() / 1000 + 300)
                            .put("aud", token.equals("pat-other") ? "other" : "gateway")
                            .put("scope", token.equals("pat-read") ? "message:read" : "message:send"));
                }
            };
        }
        @Bean MessageTransport<String> transport() {
            return new MessageTransport<>() {
                public String name() { return "mail"; }
                public Class<String> attributes() { return String.class; }
                public List<Field> fields() { return List.of(new Field("content", null, String.class),
                        new Field("bcc", null, String[].class)); }
                public String resolve(MessageContext input) {
                    assertEquals(ID, input.correlationId());
                    return input.fields().get("content").stringValue();
                }
            };
        }
        @Bean Outbox outbox() { return new Outbox(); }
    }

    static class Outbox implements MessageProviderFactory<String> {
        final AtomicInteger attempts = new AtomicInteger();
        final CountDownLatch started = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        volatile String content;
        final ConcurrentLinkedQueue<SendAudit> audits = new ConcurrentLinkedQueue<>();
        @EventListener public void checked(SendAudit event) { audits.add(event); }
        public String type() { return "probe"; }
        public String transport() { return "mail"; }
        public Class<String> attributes() { return String.class; }
        public List<Field> fields() { return List.of(); }
        public MessageProvider<String> create(ProviderConfiguration config) {
            return (text, context) -> {
                if (text.equals("invalid")) throw new IllegalArgumentException(BCC);
                if (text.equals("bug")) throw new IllegalStateException(BCC);
                return List.of(delivery(text, "accepted"), delivery(text, "unknown"));
            };
        }
        private Delivery delivery(String text, String status) {
            return new Delivery() {
                public DeliveryTarget target() { return new DeliveryTarget(BCC); }
                public DeliveryOutcome execute() {
                    content = text;
                    attempts.incrementAndGet();
                    if (text.equals("hold")) {
                        started.countDown();
                        try {
                            assertTrue(release.await(15, TimeUnit.SECONDS));
                        } catch (InterruptedException interrupted) {
                            throw new AssertionError(interrupted);
                        }
                    }
                    return new DeliveryOutcome(status, BCC, BCC);
                }
            };
        }
    }

    private ConfigurableApplicationContext start(String profiles) {
        return start(profiles, true);
    }

    private ConfigurableApplicationContext start(String profiles, boolean introspect) {
        return start(profiles, introspect, new MockEnvironment());
    }

    private ConfigurableApplicationContext start(String profiles, boolean introspect, MockEnvironment environment) {
        return new SpringApplicationBuilder(Application.class, Fixtures.class).environment(environment).run(
                "--spring.config.location=optional:classpath:/",
                "--spring.profiles.active=" + profiles, "--spring.main.banner-mode=off",
                "--server.address=127.0.0.1", "--server.port=" + port,
                "--management.server.address=127.0.0.1", "--management.server.port=0",
                "--chthonios.service.health.category=MESSAGE", "--chthonios.service.versions.audience=gateway",
                "--spring.artemis.embedded.data-directory=" + home,
                "--chthonios.home=" + home, "--chthonios.service.replyto.suffix=node.1",
                "--chthonios.cluster.passphrase=" + KEY, "--chthonios.service.http.url=" + origin,
                "--chthonios.service.iam.base-url=" + origin + "/iam", profiles.contains("standalone")
                        ? "--chthonios.service.message.realms[0]=test" : "--chthonios.service.message.realms=test",
                "--chthonios.service.message.audience=gateway", "--chthonios.service.message.max-plans=1",
                "--chthonios.service.message.client.id=" + (introspect ? "reader" : ""),
                "--chthonios.service.message.client.secret=" + (introspect ? "secret" : ""),
                "--chthonios.service.message.default-transports=mail",
                "--chthonios.service.message.transports.mail.default-providers=probe",
                "--chthonios.service.message.transports.mail.providers.probe.type=probe");
    }

    private HttpResponse<String> post(String path, String type, String body, String token, String... headers)
            throws Exception {
        var request = HttpRequest.newBuilder(URI.create(origin + path)).header("Content-Type", type)
                .header(CORRELATION_ID, ID).header(IAM_AUTH_SUBJECT, "forged")
                .header(IAM_AUTH_DETAILS, "{\"subject\":\"forged\",\"scopes\":[\"message:send\"]}")
                .header("x-chth-message-bcc", BCC).POST(HttpRequest.BodyPublishers.ofString(body));
        if (path.equals(PEER)) request.header(MESSAGE_OPERATION, "send");
        if (token != null) request.header(path.equals(PEER) ? IAM_TOKEN : "Authorization",
                path.equals(PEER) ? token : "Bearer " + token);
        if (headers.length > 0) request.headers(headers);
        try (var client = HttpClient.newHttpClient()) {
            var reply = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
            confidential(reply.headers().map() + reply.body());
            return reply;
        }
    }

    private static void confidential(String response) {
        for (String privateValue : List.of(BCC, "private-content", TOKEN, KEY, "forged")) {
            assertFalse(response.contains(privateValue));
        }
    }

    private record Reply(int status, String body) {}

    private Reply call(ConfigurableApplicationContext server, String path, String token, String body) throws Exception {
        if (path.equals(QUEUE)) {
            var reply = server.getBean(ProducerTemplate.class).request(QUEUE, exchange -> {
                var message = exchange.getMessage();
                message.setHeader(IAM_AUTH_DETAILS, "{\"subject\":\"forged\",\"scopes\":[\"message:send\"]}");
                message.setHeader(IAM_AUTH_SUBJECT, "forged");
                message.setHeader("x-chth-message-bcc", BCC);
                message.setHeader(CORRELATION_ID, ID);
                message.setHeader(MESSAGE_OPERATION, "send");
                if (token != null) message.setHeader(IAM_TOKEN, token);
                message.setBody(body);
            });
            assertFalse(reply.isFailed());
            var response = reply.getMessage();
            assertEquals(Set.of(CORRELATION_ID, MESSAGE_STATUS), response.getHeaders().keySet());
            assertEquals(ID, response.getHeader(CORRELATION_ID));
            String json = response.getBody(String.class);
            confidential(json);
            return new Reply(response.getHeader(MESSAGE_STATUS, Integer.class), json);
        }
        var response = post(path, JSON, body, token, CLUSTER_PASSPHRASE, KEY);
        assertEquals(ID, response.headers().firstValue(CORRELATION_ID).orElseThrow());
        int status = Integer.parseInt(response.headers().firstValue(MESSAGE_STATUS).orElseThrow());
        assertEquals(path.equals(PEER) ? 200 : status, response.statusCode());
        return new Reply(status, response.body());
    }

    @Test void samePolicyAtAllBoundaries(CapturedOutput output) throws Exception {
        try (var server = start("http"); var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            assertNotNull(server.getBean(MessageApi.class));
            var outbox = server.getBean(Outbox.class);
            var forgedAttempts = outbox.attempts;
            var paths = List.of(SEND, QUEUE, PEER);
            var statuses = new ArrayList<Integer>();
            for (String path : paths) {
                assertEquals(401, call(server, path, null, BODY).status());
                assertEquals(401, call(server, path, "pat-invalid", BODY).status());
                assertEquals(403, call(server, path, "pat-other", BODY).status());
                assertEquals(403, call(server, path, "pat-read", BODY).status());
                assertEquals(400, call(server, path, TOKEN, "{\"content\":1,\"content\":\"a\"}").status());
                assertEquals(500, call(server, path, TOKEN, "\"bug\"").status());
                var invalid = call(server, path, TOKEN, "\"invalid\"");
                assertEquals(400, invalid.status());
                assertEquals("transports.mail.providers.probe: invalid value",
                        MAPPER.readTree(invalid.body()).get("errors").get(0).stringValue());
            }
            var duplicate = post(SEND, JSON, BODY, TOKEN, CORRELATION_ID, "other");
            assertEquals(400, duplicate.statusCode());
            assertEquals("400", duplicate.headers().firstValue(MESSAGE_STATUS).orElseThrow());
            assertTrue(duplicate.headers().firstValue("Content-Type").orElse("").startsWith(JSON));
            assertEquals("message: invalid value", MAPPER.readTree(duplicate.body()).at("/errors/0").asString());
            assertEquals(401, post(PEER, JSON, BODY, TOKEN).statusCode());
            assertEquals(401, post(PEER, JSON, BODY, TOKEN, CLUSTER_PASSPHRASE, "wrong").statusCode());
            for (String path : List.of(SEND, PEER)) {
                assertEquals("400", post(path, JSON, BODY, TOKEN, SELECT, "mail", SELECT, "mail",
                        CLUSTER_PASSPHRASE, KEY).headers().firstValue(MESSAGE_STATUS).orElseThrow());
                assertEquals(415, post(path, "application/x-www-form-urlencoded", "access_token=" + TOKEN,
                        null, CLUSTER_PASSPHRASE, KEY).statusCode());
            }
            var sdk = server.getBean(Messages.class);
            statuses.add(Integer.parseInt(sdk.send("private-content", Map.of()).getHeader(MESSAGE_STATUS)));
            statuses.add(Integer.parseInt(sdk.send("private-content", Map.of(IAM_TOKEN, "pat-read")).getHeader(MESSAGE_STATUS)));
            var credentials = Map.of("Authorization", "Bearer " + TOKEN, CORRELATION_ID, ID);
            var invalid = sdk.send("invalid", credentials);
            statuses.add(Integer.parseInt(invalid.getHeader(MESSAGE_STATUS)));
            assertTrue(invalid.getHeader(MESSAGE_ERRORS).contains("transports.mail.providers.probe"));
            assertEquals(0, forgedAttempts.get());

            var busy = workers.submit(() -> sdk.send("hold", credentials));
            try {
                assertTrue(outbox.started.await(5, TimeUnit.SECONDS));
                for (String path : paths) assertEquals(503, call(server, path, TOKEN, BODY).status());
                statuses.add(Integer.parseInt(sdk.send("private-content", credentials).getHeader(MESSAGE_STATUS)));
            } finally {
                outbox.release.countDown();
            }
            assertEquals("200", busy.get().getHeader(MESSAGE_STATUS));
            var restReport = MAPPER.readValue(call(server, SEND, TOKEN, BODY).body(), DeliveryReport.class);
            assertEquals(List.of("accepted", "unknown"), restReport.deliveries().stream().map(d -> d.status()).toList());
            assertEquals(restReport, MAPPER.readValue(call(server, QUEUE, TOKEN, BODY).body(), DeliveryReport.class));
            assertEquals(restReport, MAPPER.readValue(call(server, PEER, TOKEN, BODY).body(), DeliveryReport.class));
            var result = sdk.send("private-content", credentials);
            statuses.add(Integer.parseInt(result.getHeader(MESSAGE_STATUS)));
            var busReport = result.getBody();
            assertEquals(restReport, busReport);
            assertEquals(List.of(401, 403, 400, 503, 200), statuses);
            assertEquals(200, post(SEND, "text/plain", BODY, TOKEN).statusCode());
            assertEquals(BODY, outbox.content);
            assertEquals(12, outbox.attempts.get());
            assertFalse(outbox.audits.isEmpty());
            for (var event : outbox.audits) assertEquals(new SendAudit("test", "verified", ID), event);
        }
        confidential(output.getAll());
    }

    @Test void limitsWireBytesEvenWithUnknownLength() throws Exception {
        try (var server = start("http"); var client = HttpClient.newHttpClient()) {
            var oversized = "\"" + "é".repeat(4 * 1024 * 1024) + "\"";
            var wire = oversized.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            for (String path : List.of(SEND, PEER)) {
                for (var body : List.of(HttpRequest.BodyPublishers.ofByteArray(wire),
                        HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(wire)))) {
                    var request = HttpRequest.newBuilder(URI.create(origin + path))
                            .headers("Content-Type", JSON, IAM_TOKEN, TOKEN, CORRELATION_ID, ID);
                    if (path.equals(PEER)) request.headers(CLUSTER_PASSPHRASE, KEY, MESSAGE_OPERATION, "send");
                    var reply = client.send(request.POST(body).build(), HttpResponse.BodyHandlers.ofString());
                    assertEquals(path.equals(PEER) ? 200 : 400, reply.statusCode());
                    assertEquals("400", reply.headers().firstValue(MESSAGE_STATUS).orElseThrow());
                    assertEquals("message: invalid value", MAPPER.readTree(reply.body()).get("errors").get(0).stringValue());
                }
            }
            assertEquals(400, call(server, QUEUE, TOKEN, oversized).status());
            assertEquals(0, server.getBean(Outbox.class).attempts.get());
        }
    }

    @ParameterizedTest
    @CsvSource({
            "'http,amq',jms:queue:",
            "'http,amq-exclusive-reply-to',jms:queue:",
            "'standalone,amq',jms:queue:",
            "'amq,standalone',direct:",
            "'http,standalone',direct:",
            "'amq,http',direct:"
    })
    void lastTransportProfileWins(String profiles, String prefix) throws Exception {
        try (var server = start(profiles)) {
            assertEquals(prefix + "PRIVILEGED.QUEUE.SERVICE.MESSAGE.REQ.V1",
                    server.getBean(MessageRoutes.class).consumerUri());
            assertEquals("200", server.getBean(Messages.class).send("private-content",
                    Map.of(IAM_TOKEN, TOKEN, CORRELATION_ID, ID)).getHeader(MESSAGE_STATUS));
            assertEquals(2, server.getBean(Outbox.class).attempts.get());
        }
    }

    @Test void combinedProfilesPreserveExplicitServerAndSdkDestinations() throws Exception {
        var environment = new MockEnvironment()
                .withProperty("chthonios.service.message.queue.uri", "direct:CUSTOM")
                .withProperty("chthonios.service.message.queue.uri.sdk", "direct:CUSTOM?block=false");
        try (var server = start("amq,standalone", true, environment)) {
            assertEquals("direct:CUSTOM", server.getBean(MessageRoutes.class).consumerUri());
            assertEquals("200", server.getBean(Messages.class).send("private-content",
                    Map.of(IAM_TOKEN, TOKEN, CORRELATION_ID, ID)).getHeader(MESSAGE_STATUS));
        }
    }

    @Test void personalTokensRequireExplicitIntrospectionCredentials() throws Exception {
        try (var server = start("standalone", false)) {
            assertEquals(401, call(server, SEND, TOKEN, BODY).status());
            assertEquals(401, call(server, QUEUE, TOKEN, BODY).status());
            assertEquals(0, server.getBean(Outbox.class).attempts.get());
        }
    }

    @Test void standaloneUsesDirectWithoutEnablingPeer() throws Exception {
        try (var server = start("standalone")) {
            assertEquals("200", server.getBean(Messages.class).send("private-content",
                    Map.of(IAM_TOKEN, TOKEN, CORRELATION_ID, ID)).getHeader(MESSAGE_STATUS));
            assertEquals(404, post(PEER, JSON, BODY, TOKEN, CLUSTER_PASSPHRASE, KEY).statusCode());
            assertEquals(2, server.getBean(Outbox.class).attempts.get());
        }
    }
}
