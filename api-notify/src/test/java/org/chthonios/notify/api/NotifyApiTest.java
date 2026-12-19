package org.chthonios.notify.api;

import org.apache.camel.ProducerTemplate;
import org.chthonios.core.model.RemoteExchange;
import org.chthonios.core.model.message.DeliveryReport;
import org.chthonios.core.model.message.DeliveryResult;
import org.chthonios.core.model.message.MessageRequest;
import org.chthonios.core.model.notify.NotifyContent;
import org.chthonios.core.model.notify.NotifyRequest;
import org.chthonios.core.model.notify.TypeDefinition;
import org.chthonios.core.model.user.Addresses;
import org.chthonios.core.model.user.Recipient;
import org.chthonios.core.model.user.ResolveReply;
import org.chthonios.core.sdk.Iam;
import org.chthonios.core.sdk.Notifications;
import org.chthonios.notify.Application;
import org.chthonios.notify.conf.NotifySettings;
import org.chthonios.notify.send.ClientGrant;
import org.chthonios.notify.send.Dispatcher;
import org.chthonios.notify.service.NotifyService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.TestSocketUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import static org.chthonios.core.bus.Headers.*;
import static org.junit.jupiter.api.Assertions.*;

@Isolated
@ExtendWith(OutputCaptureExtension.class)
class NotifyApiTest {
    private static final JsonMapper JSON = JsonMapper.shared();
    private static final String AUDIENCE = "https://service-user-v1.dev.chthonios.org";
    private static final String PATH = "/notify";
    private static final String PEER = "/notify/exchange/notify";
    private static final String KEY = "peer-key";
    private static final int LIMIT = 256 * 1024;
    /**
     * The SDK's wait for every call in this test, long enough that only the deliberately slow send outlasts it; the
     * slow send answers well after it.
     */
    private static final int REPLY_TIMEOUT_MS = 10_000, SLOW_MS = 14_000;
    private static final String sender = "pat-sender", quiet = "pat-quiet", admin = "pat-admin",
            partnerAdmin = "pat-partner-admin", partnerSender = "pat-partner-sender";
    private static final String NOTIFY = "{\"type\":\"deploy/failed\",\"severity\":\"critical\",\"content\":"
            + "{\"text\":\"Deploy failed\"},\"users\":[\"alice\"]}";
    /** What the fake resolve was asked: realm and correlation ID. */
    static final List<List<String>> RESOLVES = new CopyOnWriteArrayList<>();
    /** The text of each api-message request the fake sender received. */
    static final List<String> SENT = new CopyOnWriteArrayList<>();
    @TempDir Path home;
    private final int port = TestSocketUtils.findAvailableTcpPort();
    private final String origin = "http://127.0.0.1:" + port;

    record Api(int status, String text) {
        JsonNode body() { return JSON.readTree(text); }
    }

    static class Fixtures {
        @Bean @Primary Iam localIam() {
            return new Iam() {
                @Override public Reply call(String realm, String op, String auth, Map<String, ?> parameters) {
                    String token = (String) parameters.get("token");
                    String owner = token.startsWith("pat-partner") ? "partner" : "default";
                    var inactive = new Reply(200, JSON.createObjectNode().put("active", false));
                    if (!realm.equals(owner) || !op.equals("introspect") || !Iam.basic("reader", "secret").equals(auth))
                        return inactive;
                    String subject = switch (token) {
                        case sender -> "client:deployer";
                        case quiet -> "client:quiet";
                        case admin -> "alice";
                        case partnerAdmin -> "carol";
                        case partnerSender -> "client:partner-deployer";
                        default -> "";
                    };
                    String scopes = switch (token) {
                        case quiet -> "user:resolve user:directory";
                        case admin, partnerAdmin -> "user:notify:admin";
                        default -> "user:notify";
                    };
                    var body = JSON.createObjectNode().put("active", !subject.isEmpty()).put("sub", subject)
                            .put("exp", System.currentTimeMillis() / 1000 + 300).put("scope", scopes);
                    body.putArray("aud").add(AUDIENCE);
                    return new Reply(200, body);
                }
            };
        }

        @Bean @Primary NotifyService.Resolver localResolver() {
            return (realm, request, correlationId) -> {
                RESOLVES.add(List.of(realm, correlationId));
                if (request.users().contains("outage")) throw NotifyService.ResolveFailure.noReply();
                return new ResolveReply(List.of(new Recipient("alice", "user", new Addresses(
                        List.of("alice@corp.test"), null, null, List.of("user:alice")), null, true)), List.of(),
                        List.of(), Instant.parse("2026-12-18T02:00:00Z"), false);
            };
        }

        /** Accepts every target. Content {@code slow} answers only after the SDK has stopped waiting ({@code SLOW_MS}). */
        @Bean @Primary Dispatcher localDispatcher(NotifySettings settings) {
            Dispatcher.Sender messages = (MessageRequest request, Map<String, String> headers) -> {
                String text = JSON.writeValueAsString(request.fields());
                if (text.contains("\"slow\"")) TimeUnit.MILLISECONDS.sleep(SLOW_MS);
                SENT.add(text);
                var transports = request.fields().get("transports");
                String transport = transports.propertyNames().iterator().next();
                var branch = transports.get(transport);
                String provider = branch.get("providers").propertyNames().iterator().next();
                var results = new ArrayList<DeliveryResult>();
                int unit = 0;
                for (var ignored : branch.get("to")) {
                    results.add(new DeliveryResult(++unit, transport, provider, null, "accepted", "ref-" + unit, null));
                }
                var exchange = new RemoteExchange<>(new DeliveryReport(true, results));
                exchange.setHeader(MESSAGE_STATUS, "200");
                return exchange;
            };
            return new Dispatcher(messages, (realm, correlation) -> new ClientGrant.Bearer("tok", 300), settings);
        }
    }

    private HttpResponse<String> request(String method, String path, String token, String body, String... extra)
            throws Exception {
        var request = HttpRequest.newBuilder(URI.create(origin + path)).header(CORRELATION_ID, "trace");
        if (!List.of(extra).contains("Content-Type")) request.header("Content-Type", "application/json");
        if (token != null) request.header("Authorization", "Bearer " + token);
        if (extra.length > 0) request.headers(extra);
        request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body));
        try (var client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    private Api api(String method, String path, String token, String body) throws Exception {
        var response = request(method, path, token, body);
        assertEquals(Integer.toString(response.statusCode()),
                response.headers().firstValue(NOTIFY_STATUS).orElseThrow());
        return new Api(response.statusCode(), response.body());
    }

    private Api notify(String token, String body) throws Exception {
        return api("POST", PATH, token, body);
    }

    /** A valid notification padded with trailing white space to exactly this many bytes. */
    private static String padded(int bytes) {
        return NOTIFY + " ".repeat(bytes - NOTIFY.length());
    }

    private static List<String> critical(JsonNode types, String type) {
        return JSON.treeToValue(types.get(type).get("defaults").get("critical"), List.class);
    }

    @Test void notifyAccess(CapturedOutput output) throws Exception {
        RESOLVES.clear();
        SENT.clear();
        String prefix = "chthonios.service.notify.";
        String types = "realms.%s.types[deploy/failed].defaults.critical=inbox";
        try (var server = new SpringApplicationBuilder(Application.class, Fixtures.class).run(
                "--spring.config.location=optional:classpath:/", "--spring.profiles.active=http",
                "--spring.main.banner-mode=off", "--server.address=127.0.0.1", "--server.port=" + port,
                "--management.server.address=127.0.0.1", "--management.server.port=0",
                "--spring.artemis.embedded.data-directory=" + home, "--chthonios.home=" + home,
                "--chthonios.service.replyto.suffix=node.1", "--chthonios.cluster.passphrase=" + KEY,
                "--chthonios.service.http.url=" + origin, "--chthonios.service.iam.base-url=" + origin + "/iam",
                "--spring.datasource.notify.jdbc-url=jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1",
                "--" + prefix + "client.id=reader", "--" + prefix + "client.secret=secret",
                "--" + prefix + "reply-timeout-ms=" + REPLY_TIMEOUT_MS, "--" + prefix + "default-providers.inbox=native",
                "--" + prefix + types.formatted("default"), "--" + prefix + types.formatted("partner"))) {
            // A caller holding user:notify notifies in its own realm; the correlation ID reaches resolve.
            var sent = notify(sender, NOTIFY);
            assertEquals(200, sent.status());
            assertTrue(sent.body().get("successful").booleanValue());
            assertEquals("alice", sent.body().get("recipients").get(0).get("subject").stringValue());
            assertEquals("accepted", sent.body().get("recipients").get(0).get("deliveries").get(0).get("status")
                    .stringValue());
            assertEquals(List.of("default", "trace"), RESOLVES.getLast());
            assertEquals(200, notify(partnerSender, NOTIFY).status());
            assertEquals(List.of("partner", "trace"), RESOLVES.getLast());

            // Without user:notify, or without a token, nothing is resolved or sent.
            int resolves = RESOLVES.size(), messages = SENT.size();
            assertEquals(403, notify(quiet, NOTIFY).status());
            assertEquals(403, notify(admin, NOTIFY).status());
            var anonymous = request("POST", PATH, null, NOTIFY);
            assertEquals(401, anonymous.statusCode());
            assertEquals("Bearer", anonymous.headers().firstValue("WWW-Authenticate").orElseThrow());
            assertEquals(401, notify("pat-unknown", NOTIFY).status());
            assertEquals(resolves, RESOLVES.size());
            assertEquals(messages, SENT.size());

            // Bodies are parsed strictly and never echoed; the refusal is fixed and nothing is sent.
            for (String invalid : List.of("", "[]", "null", "{}", NOTIFY + " {}",
                    NOTIFY.replace("\"deploy/failed\"", "1"),
                    NOTIFY.replace("\"users\"", "\"realm\":\"partner\",\"users\""),
                    NOTIFY.replace("\"users\":[\"alice\"]", "\"users\":[\"alice\"],\"users\":[\"bob\"]"),
                    NOTIFY.replace("[\"alice\"]", "[null]"), NOTIFY.replace("[\"alice\"]", "[1]"),
                    NOTIFY.replace("[\"alice\"]", "\"alice\""),
                    NOTIFY.replace("\"users\":[\"alice\"]", "\"groups\":[{\"name\":\"ops\"}]"),
                    NOTIFY.replace("\"users\":[\"alice\"]", "\"groups\":[{\"name\":\"ops\",\"expand\":\"yes\"}]"),
                    NOTIFY.replace("\"users\":[\"alice\"]", "\"users\":[]"),
                    NOTIFY.replace("\"Deploy failed\"", "\" \""),
                    NOTIFY.replace("\"Deploy failed\"}", "\"Deploy failed\",\"extensions\":{\"mail\":"
                            + "{\"bcc\":[\"secret-body-marker@elsewhere.test\"]}}}"),
                    NOTIFY.replace("\"Deploy failed\"}", "\"Deploy failed\",\"extra\":1}"),
                    NOTIFY.replace("critical", "urgent"),
                    NOTIFY.replace("deploy/failed", "deploy/secret-body-marker"),
                    NOTIFY.replace("[\"alice\"]", "[\"secret-body-marker\",1]"))) {
                var refused = notify(sender, invalid);
                assertEquals(400, refused.status(), invalid);
                assertFalse(refused.text().contains("secret-body-marker"), invalid);
            }
            assertEquals(messages, SENT.size());
            assertEquals(415, request("POST", PATH, sender, NOTIFY, "Content-Type",
                    "application/x-www-form-urlencoded").statusCode());

            // The limit is 256 KiB: exactly that is read, one more byte is 400.
            assertEquals(200, notify(sender, padded(LIMIT)).status());
            assertEquals(400, notify(sender, padded(LIMIT + 1)).status());

            // Recipients that cannot be resolved are 503, and nothing is sent.
            messages = SENT.size();
            assertEquals(503, notify(sender, NOTIFY.replace("alice", "outage")).status());
            assertEquals(messages, SENT.size());

            // Type administration needs user:notify:admin and stays in the admin's realm.
            var listed = api("GET", "/notify/types", admin, null);
            assertEquals(200, listed.status());
            assertEquals(List.of("inbox"), critical(listed.body(), "deploy/failed"));
            assertEquals(403, api("GET", "/notify/types", sender, null).status());
            assertEquals(401, api("GET", "/notify/types", null, null).status());
            String definition = "{\"defaults\":{\"critical\":[\"mail\",\"inbox\"]},\"floors\":{\"critical\":[\"inbox\"]}}";
            assertEquals(403, api("PUT", "/notify/types/deploy/failed", sender, definition).status());

            // A partner admin's override touches only partner, and records who made it.
            var overridden = api("PUT", "/notify/types/deploy/failed", partnerAdmin, definition);
            assertEquals(200, overridden.status());
            assertEquals(List.of("mail", "inbox"), critical(overridden.body(), "deploy/failed"));
            assertEquals(200, api("PUT", "/notify/types/deploy/started", partnerAdmin, definition).status());
            var partner = api("GET", "/notify/types", partnerAdmin, null).body();
            assertEquals(List.of("mail", "inbox"), critical(partner, "deploy/failed"));
            assertTrue(partner.has("deploy/started"));
            var unchanged = api("GET", "/notify/types", admin, null).body();
            assertEquals(List.of("inbox"), critical(unchanged, "deploy/failed"));
            assertFalse(unchanged.has("deploy/started"));
            var jdbc = server.getBean("notifyJdbcTemplate", JdbcTemplate.class);
            assertEquals(List.of("partner/carol/deploy/failed", "partner/carol/deploy/started"), jdbc.queryForList(
                    "select realm || '/' || updated_by || '/' || type from notify_type_overrides order by type",
                    String.class));
            // The default realm sees no partner type: sending it there is an unknown type.
            assertEquals(400, notify(sender, NOTIFY.replace("deploy/failed", "deploy/started")).status());
            assertEquals(200, notify(partnerSender, NOTIFY.replace("deploy/failed", "deploy/started")).status());

            // Invalid definitions and type names are 400 and never echoed.
            for (String invalid : List.of("", "[]", "{\"defaults\":{\"urgent\":[\"mail\"]}}",
                    "{\"defaults\":{\"critical\":[\"secret-body-marker\"]}}", "{\"defaults\":{},\"extra\":1}",
                    "{\"defaults\":{\"critical\":[null]}}", "{\"defaults\":{\"critical\":\"mail\"}}",
                    "{\"floors\":{\"critical\":[\"fax\"]}}", definition + " {}")) {
                var refused = api("PUT", "/notify/types/deploy/failed", partnerAdmin, invalid);
                assertEquals(400, refused.status(), invalid);
                assertFalse(refused.text().contains("secret-body-marker"), invalid);
            }
            assertEquals(400, api("PUT", "/notify/types/Deploy/failed", partnerAdmin, definition).status());

            // Clearing returns the type to configuration; a type with no override is 404.
            assertEquals(404, api("DELETE", "/notify/types/deploy/failed", admin, null).status());
            var cleared = api("DELETE", "/notify/types/deploy/failed", partnerAdmin, null);
            assertEquals(200, cleared.status());
            assertEquals(List.of("inbox"), critical(cleared.body(), "deploy/failed"));
            assertEquals(404, api("DELETE", "/notify/types/deploy/failed", partnerAdmin, null).status());
            assertEquals(200, api("DELETE", "/notify/types/deploy/started", partnerAdmin, null).status());
            assertFalse(api("GET", "/notify/types", partnerAdmin, null).body().has("deploy/started"));

            // Bus callers: the peer exchange honours the same checks and limits.
            var peer = request("POST", PEER, null, NOTIFY, CLUSTER_PASSPHRASE, KEY, NOTIFY_OPERATION, "notify",
                    IAM_TOKEN, sender);
            assertEquals(200, peer.statusCode());
            assertEquals("200", peer.headers().firstValue(NOTIFY_STATUS).orElseThrow());
            assertEquals(401, request("POST", PEER, null, NOTIFY, NOTIFY_OPERATION, "notify", IAM_TOKEN, sender)
                    .statusCode());
            assertEquals("400", request("POST", PEER, null, padded(LIMIT + 1), CLUSTER_PASSPHRASE, KEY,
                    NOTIFY_OPERATION, "notify", IAM_TOKEN, sender).headers().firstValue(NOTIFY_STATUS).orElseThrow());
            assertEquals("400", request("POST", PEER, null, padded(100_000), CLUSTER_PASSPHRASE, KEY,
                    NOTIFY_OPERATION, "types", IAM_TOKEN, admin).headers().firstValue(NOTIFY_STATUS).orElseThrow());
            assertEquals("403", request("POST", PEER, null, NOTIFY, CLUSTER_PASSPHRASE, KEY, NOTIFY_OPERATION,
                    "notify", IAM_TOKEN, quiet).headers().firstValue(NOTIFY_STATUS).orElseThrow());

            // Forged identity headers with no token are refused, on the queue and through the peer exchange.
            resolves = RESOLVES.size();
            var producer = server.getBean(ProducerTemplate.class);
            for (String operation : List.of("notify", "types", "clearType")) {
                var forged = producer.request("direct:PRIVILEGED.QUEUE.SERVICE.NOTIFY.REQ.V1", input -> {
                    var message = input.getMessage();
                    message.setHeader(IAM_AUTH_SUBJECT, "carol");
                    message.setHeader(IAM_AUTH_DETAILS, "{\"realm\":\"partner\",\"subject\":\"carol\","
                            + "\"scopes\":[\"user:notify\",\"user:notify:admin\"]}");
                    message.setHeader(IAM_REALM, "partner");
                    message.setHeader(CORRELATION_ID, "trace");
                    message.setHeader(NOTIFY_OPERATION, operation);
                    message.setBody("clearType".equals(operation) ? "{\"type\":\"deploy/failed\"}"
                            : "notify".equals(operation) ? NOTIFY : "{}");
                });
                assertEquals(Map.of(CORRELATION_ID, "trace", NOTIFY_STATUS, "401"), forged.getMessage().getHeaders(),
                        operation);
            }
            var forgedPeer = request("POST", PEER, null, NOTIFY, CLUSTER_PASSPHRASE, KEY, NOTIFY_OPERATION, "notify",
                    IAM_AUTH_SUBJECT, "client:deployer");
            assertEquals("401", forgedPeer.headers().firstValue(NOTIFY_STATUS).orElseThrow());
            assertEquals(resolves, RESOLVES.size());

            // The SDK carries every operation over the bus, with the caller's correlation ID.
            var sdk = server.getBean(Notifications.class);
            var request = new NotifyRequest("deploy/failed", "critical", new NotifyContent("Deploy failed", Map.of()),
                    List.of("alice"), List.of());
            var report = sdk.notify(request, Map.of(IAM_TOKEN, sender, CORRELATION_ID, "sdk-trace"));
            assertEquals("200", report.getHeader(NOTIFY_STATUS));
            assertTrue(report.getBody().successful());
            assertEquals(List.of("default", "sdk-trace"), RESOLVES.getLast());
            assertEquals("403", sdk.notify(request, Map.of(IAM_TOKEN, quiet)).getHeader(NOTIFY_STATUS));
            assertNull(sdk.notify(request, Map.of(IAM_TOKEN, quiet)).getBody());
            assertEquals("401", sdk.types(Map.of()).getHeader(NOTIFY_STATUS));
            var type = new TypeDefinition(Map.of("critical", List.of("mail")), Map.of("critical", Set.of("inbox")));
            assertEquals(List.of("mail"), sdk.overrideType("deploy/failed", type, Map.of(IAM_TOKEN, partnerAdmin))
                    .getBody().get("deploy/failed").defaults().get("critical"));
            assertEquals(List.of("inbox"), sdk.types(Map.of(IAM_TOKEN, admin)).getBody().get("deploy/failed")
                    .defaults().get("critical"));
            assertEquals(List.of("inbox"), sdk.clearType("deploy/failed", Map.of(IAM_TOKEN, partnerAdmin))
                    .getBody().get("deploy/failed").defaults().get("critical"));
            assertEquals("404", sdk.clearType("deploy/failed", Map.of(IAM_TOKEN, partnerAdmin))
                    .getHeader(NOTIFY_STATUS));

            // A lost reply leaves the caller uncertain, never with a guessed report: here the notification went out.
            messages = SENT.size();
            var slow = new NotifyRequest("deploy/failed", "critical", new NotifyContent("slow", Map.of()),
                    List.of("alice"), List.of());
            var lost = assertThrows(IOException.class, () -> sdk.notify(slow, Map.of(IAM_TOKEN, sender)));
            assertEquals(Notifications.OUTCOME_UNKNOWN, lost.getMessage());
            long deadline = System.currentTimeMillis() + SLOW_MS;
            while (SENT.size() == messages && System.currentTimeMillis() < deadline) TimeUnit.MILLISECONDS.sleep(50);
            assertEquals(messages + 1, SENT.size());

            assertFalse(output.getAll().contains("secret-body-marker"));
            assertFalse(output.getAll().contains("alice@corp.test"));
            assertFalse(output.getAll().contains("Deploy failed"));
        }
    }
}
