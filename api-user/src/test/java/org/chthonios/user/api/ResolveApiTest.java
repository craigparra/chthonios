package org.chthonios.user.api;

import org.apache.camel.ProducerTemplate;
import org.chthonios.core.model.user.GroupSelector;
import org.chthonios.core.model.user.ResolveRequest;
import org.chthonios.core.sdk.Iam;
import org.chthonios.core.sdk.Users;
import org.chthonios.user.Application;
import org.chthonios.user.directory.DirectorySnapshot;
import org.chthonios.user.directory.SnapshotCache;
import org.chthonios.user.spi.DirectoryScan;
import org.chthonios.user.spi.DirectorySource;
import org.chthonios.user.spi.DirectorySourceFactory;
import org.chthonios.user.spi.PrincipalKind;
import org.chthonios.user.spi.SourceConfiguration;
import org.chthonios.user.spi.SourceGroup;
import org.chthonios.user.spi.SourcePrincipal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.util.TestSocketUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.chthonios.core.bus.Headers.*;
import static org.junit.jupiter.api.Assertions.*;

@Isolated
@ExtendWith(OutputCaptureExtension.class)
class ResolveApiTest {
    private static final JsonMapper JSON = JsonMapper.shared();
    private static final String AUDIENCE = "https://service-user-v1.dev.chthonios.org";
    private static final String PATH = "/user/resolve";
    private static final String PEER = "/user/exchange/user";
    private static final String KEY = "peer-key";
    private static final int LIMIT = 256 * 1024;
    private static final String notifier = "pat-notifier", person = "pat-person", noScope = "pat-no-scope",
            partnerNotifier = "pat-partner-notifier";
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
                        case notifier -> "client:notifier";
                        case person -> "alice";
                        case noScope -> "client:quiet";
                        case partnerNotifier -> "client:partner-notifier";
                        default -> "";
                    };
                    String scopes = token.equals(noScope) ? "user:directory" : "user:resolve";
                    var body = JSON.createObjectNode().put("active", !subject.isEmpty()).put("sub", subject)
                            .put("exp", System.currentTimeMillis() / 1000 + 300).put("scope", scopes);
                    body.putArray("aud").add(AUDIENCE);
                    return new Reply(200, body);
                }
            };
        }

        @Bean @Primary SnapshotCache localSnapshots() {
            return new SnapshotCache() {
                @Override public Optional<DirectorySnapshot> get(String realm) { return Optional.empty(); }
                @Override public void put(String realm, DirectorySnapshot snapshot, Duration ttl) {}
            };
        }

        @Bean DirectorySourceFactory fakeDirectory() {
            return new DirectorySourceFactory() {
                @Override public String type() { return "fake"; }
                @Override public DirectorySource create(SourceConfiguration config) {
                    return new DirectorySource() {
                        @Override public String name() { return config.name(); }
                        @Override public DirectoryScan scan(String realm) {
                            return config.name().equals("corp")
                                    ? new DirectoryScan(List.of(person("alice", "alice@corp.test")), List.of(
                                            new SourceGroup("all-staff", "all@corp.test", Set.of("alice"))))
                                    : new DirectoryScan(List.of(person("carol", "carol@partner.test")), List.of());
                        }
                    };
                }
            };
        }

        private static SourcePrincipal person(String subject, String mail) {
            return new SourcePrincipal(subject, "anchor-" + subject, PrincipalKind.PERSON, subject.toUpperCase(),
                    mail, null, null, null, null, null, null, null, null);
        }
    }

    private HttpResponse<String> request(String path, String token, String body, String... extra) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(origin + path)).header(CORRELATION_ID, "trace");
        if (!List.of(extra).contains("Content-Type")) request.header("Content-Type", "application/json");
        if (token != null) request.header("Authorization", "Bearer " + token);
        if (extra.length > 0) request.headers(extra);
        request.POST(body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        try (var client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    private Api api(String token, String body) throws Exception {
        var response = request(PATH, token, body);
        assertEquals(Integer.toString(response.statusCode()), response.headers().firstValue(USER_STATUS).orElseThrow());
        return new Api(response.statusCode(), response.body());
    }

    /** {"users":["alice"]} padded with trailing white space to exactly this many bytes. */
    private static String padded(int bytes) {
        String json = "{\"users\":[\"alice\"]}";
        return json + " ".repeat(bytes - json.length());
    }

    @Test void resolveIsForServiceClients(CapturedOutput output) throws Exception {
        String prefix = "chthonios.service.user.";
        try (var server = new SpringApplicationBuilder(Application.class, Fixtures.class).run(
                "--spring.config.location=optional:classpath:/", "--spring.profiles.active=http",
                "--spring.main.banner-mode=off", "--server.address=127.0.0.1", "--server.port=" + port,
                "--management.server.address=127.0.0.1", "--management.server.port=0",
                "--spring.artemis.embedded.data-directory=" + home, "--chthonios.home=" + home,
                "--chthonios.service.replyto.suffix=node.1", "--chthonios.cluster.passphrase=" + KEY,
                "--chthonios.service.http.url=" + origin, "--chthonios.service.iam.base-url=" + origin + "/iam",
                "--" + prefix + "client.id=reader", "--" + prefix + "client.secret=secret",
                "--" + prefix + "cache.secret=synthetic-secret", "--" + prefix + "cache.salt=synthetic-salt",
                "--" + prefix + "cache.iterations=1000",
                "--" + prefix + "directory.corp.type=fake", "--" + prefix + "directory.guests.type=fake",
                "--" + prefix + "realms.default.directory=corp", "--" + prefix + "realms.partner.directory=guests")) {
            // A client holding user:resolve resolves; the realm is its own.
            var resolved = api(notifier, "{\"users\":[\"ALICE\",\"carol\"],\"groups\":[{\"name\":\"all-staff\","
                    + "\"expand\":false}],\"type\":\"inbox/message\"}");
            assertEquals(200, resolved.status());
            assertEquals("alice", resolved.body().get("recipients").get(0).get("subject").stringValue());
            assertEquals(List.of("alice@corp.test"), JSON.treeToValue(
                    resolved.body().get("recipients").get(0).get("addresses").get("mail"), List.class));
            assertEquals(List.of("carol"), refused(resolved.body()));
            assertEquals("all@corp.test", resolved.body().get("channels").get(0).get("target").stringValue());

            // A person token holding the scope, a client without it and no token are refused.
            assertEquals(403, api(person, "{\"users\":[\"alice\"]}").status());
            assertEquals(403, api(noScope, "{\"users\":[\"alice\"]}").status());
            assertEquals(401, api(null, "{\"users\":[\"alice\"]}").status());

            // Another realm's client cannot see this realm's people.
            var partner = api(partnerNotifier, "{\"users\":[\"alice\",\"carol\"]}");
            assertEquals(200, partner.status());
            assertEquals(List.of("carol"), subjects(partner.body()));
            assertEquals(List.of("alice"), refused(partner.body()));
            assertEquals("unknown", partner.body().get("refused").get(0).get("reason").stringValue());

            // The limit is 256 KiB: exactly that is read, one more byte is 400, and the other routes keep 64 KiB (see the peer checks below).
            assertEquals(200, api(notifier, padded(LIMIT)).status());
            assertEquals(400, api(notifier, padded(LIMIT + 1)).status());
            assertEquals(200, api(notifier, padded(64 * 1024 + 1)).status());
            var names = new java.util.ArrayList<String>();
            for (int i = 0; i < 1500; i++) names.add("\"" + "u".repeat(56) + String.format("%04d", i) + "\"");
            String many = "{\"users\":[" + String.join(",", names) + "]}";
            assertTrue(many.length() > 64 * 1024 && many.length() < LIMIT);
            assertEquals(1500, api(notifier, many).body().get("refused").size());

            // Bodies are parsed strictly and never echoed.
            for (String invalid : List.of("", "[]", "null", "{\"users\":\"alice\"}", "{\"users\":[1]}",
                    "{\"users\":[null]}", "{\"users\":[\"x\"],\"users\":[\"y\"]}", "{\"users\":[\"x\"]} {}",
                    "{\"users\":[\"x\"],\"realm\":\"partner\"}", "{\"groups\":[{\"name\":\"g\",\"expand\":true,"
                    + "\"extra\":1}]}", "{\"groups\":[{\"name\":\"g\",\"expand\":\"yes\"}]}", "{\"groups\":[null]}",
                    "{\"groups\":[{\"name\":\"g\",\"expand\":true},{\"name\":\"G\",\"expand\":true}]}",
                    "{\"type\":1}", "{\"users\":[\"secret-body-marker\"," + "1]}")) {
                var refusedBody = api(notifier, invalid);
                assertEquals(400, refusedBody.status(), invalid);
                assertFalse(refusedBody.text().contains("secret-body-marker"));
            }
            assertEquals(415, request(PATH, notifier, "{}", "Content-Type", "application/x-www-form-urlencoded")
                    .statusCode());

            // Bus callers: the peer exchange honours the same limits and the same checks.
            var peer = request(PEER, null, padded(100_000), CLUSTER_PASSPHRASE, KEY, USER_OPERATION, "resolve",
                    IAM_TOKEN, notifier);
            assertEquals("200", peer.headers().firstValue(USER_STATUS).orElseThrow());
            var oversize = request(PEER, null, padded(LIMIT + 1), CLUSTER_PASSPHRASE, KEY, USER_OPERATION, "resolve",
                    IAM_TOKEN, notifier);
            assertEquals("400", oversize.headers().firstValue(USER_STATUS).orElseThrow());
            var other = request(PEER, null, padded(100_000), CLUSTER_PASSPHRASE, KEY, USER_OPERATION, "search",
                    IAM_TOKEN, notifier);
            assertEquals("400", other.headers().firstValue(USER_STATUS).orElseThrow());
            var peerPerson = request(PEER, null, "{}", CLUSTER_PASSPHRASE, KEY, USER_OPERATION, "resolve",
                    IAM_TOKEN, person);
            assertEquals("403", peerPerson.headers().firstValue(USER_STATUS).orElseThrow());

            // Forged identity headers with no token are refused as on every other route.
            var producer = server.getBean(ProducerTemplate.class);
            for (String size : List.of("{}", padded(100_000))) {
                var forged = producer.request("direct:PRIVILEGED.QUEUE.SERVICE.USER.REQ.V1", input -> {
                    var message = input.getMessage();
                    message.setHeader(IAM_AUTH_SUBJECT, "client:notifier");
                    message.setHeader(IAM_AUTH_DETAILS,
                            "{\"subject\":\"client:notifier\",\"scopes\":[\"user:resolve\"]}");
                    message.setHeader(CORRELATION_ID, "trace");
                    message.setHeader(USER_OPERATION, "resolve");
                    message.setBody(size);
                });
                assertEquals(Map.of(CORRELATION_ID, "trace", USER_STATUS, "401"), forged.getMessage().getHeaders());
            }
            var forgedPeer = request(PEER, null, "{}", CLUSTER_PASSPHRASE, KEY, USER_OPERATION, "resolve",
                    IAM_AUTH_SUBJECT, "client:notifier");
            assertEquals("401", forgedPeer.headers().firstValue(USER_STATUS).orElseThrow());

            // The SDK carries the request over the bus.
            var sdk = server.getBean(Users.class);
            var reply = sdk.resolve(new ResolveRequest(List.of("alice"),
                    List.of(new GroupSelector("all-staff", true)), null), Map.of(IAM_TOKEN, notifier));
            assertEquals("alice", reply.getBody().recipients().getFirst().subject());
            assertEquals("403", sdk.resolve(new ResolveRequest(List.of("alice"), null, null), Map.of(IAM_TOKEN, person))
                    .getHeader(USER_STATUS));
            assertEquals("401", sdk.resolve(new ResolveRequest(List.of("alice"), null, null), Map.of())
                    .getHeader(USER_STATUS));
            assertThrows(IllegalArgumentException.class, () -> sdk.resolve(null, Map.of(IAM_TOKEN, notifier)));

            assertFalse(output.getAll().contains("secret-body-marker"));
            assertFalse(output.getAll().contains("alice@corp.test"));
        }
    }

    private static List<String> subjects(JsonNode reply) {
        return reply.get("recipients").valueStream().map(r -> r.get("subject").stringValue()).toList();
    }

    private static List<String> refused(JsonNode reply) {
        return reply.get("refused").valueStream().map(r -> r.get("name").stringValue()).toList();
    }
}
