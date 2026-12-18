package org.chthonios.user.api;

import org.apache.camel.ProducerTemplate;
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
import org.chthonios.user.spi.SourceUnavailableException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;

import static org.chthonios.core.bus.Headers.*;
import static org.junit.jupiter.api.Assertions.*;

@Isolated
@ExtendWith(OutputCaptureExtension.class)
class UserApiTest {
    private static final JsonMapper JSON = JsonMapper.shared();
    private static final String AUDIENCE = "https://service-user-v1.dev.chthonios.org";
    private static final String PEER = "/user/exchange/user";
    private static final String KEY = "peer-key";
    private static final String SECRET = "cn=hidden,dc=corp,dc=example ldap.corp.example";
    @TempDir Path home;
    private final int port = TestSocketUtils.findAvailableTcpPort();
    private final String origin = "http://127.0.0.1:" + port;

    record Api(int status, JsonNode body) {}

    static class Fixtures {
        @Bean @Primary Iam localIam() {
            return new Iam() {
                @Override public Reply call(String realm, String op, String auth, Map<String, ?> parameters) {
                    String token = (String) parameters.get("token");
                    String owner = token.startsWith("pat-partner") ? "partner"
                            : token.startsWith("pat-down") ? "down" : "default";
                    var inactive = new Reply(200, JSON.createObjectNode().put("active", false));
                    if (!realm.equals(owner) || !op.equals("introspect") || !Iam.basic("reader", "secret").equals(auth))
                        return inactive;
                    String subject = switch (token) {
                        case "pat-client" -> "client:reporter";
                        case "pat-partner" -> "carol";
                        case "pat-directory", "pat-profile", "pat-self-only", "pat-mixed", "pat-expired", "pat-down" ->
                                "alice";
                        default -> "";
                    };
                    String scopes = switch (token) {
                        case "pat-directory" -> "user:directory";
                        case "pat-profile" -> "user:profile";
                        case "pat-self-only" -> "user:self";
                        default -> "user:self user:directory user:profile";
                    };
                    long exp = System.currentTimeMillis() / 1000 + (token.equals("pat-expired") ? -60 : 300);
                    var body = JSON.createObjectNode().put("active", !subject.isEmpty()).put("sub", subject)
                            .put("exp", exp).put("scope", scopes);
                    var audiences = body.putArray("aud").add(AUDIENCE);
                    if (token.equals("pat-mixed")) audiences.add("https://other.example");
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
                        @Override public DirectoryScan scan(String realm) throws SourceUnavailableException {
                            return switch (config.name()) {
                                case "corp" -> corp();
                                case "guests" -> new DirectoryScan(List.of(person("carol", null)), List.of());
                                default -> throw new SourceUnavailableException(SECRET);
                            };
                        }
                    };
                }
            };
        }

        private static DirectoryScan corp() {
            var people = new ArrayList<SourcePrincipal>();
            people.add(person("alice", "bob"));
            people.add(person("bob", null));
            IntStream.range(0, 30).forEach(i -> people.add(person("staff%02d".formatted(i), "bob")));
            people.add(new SourcePrincipal("svc-build", "s", PrincipalKind.SERVICE, "Build", null, null, null, null,
                    null, null, null, null, null));
            return new DirectoryScan(people, List.of(new SourceGroup("engineers", null, Set.of("alice", "bob"))));
        }

        private static SourcePrincipal person(String subject, String manager) {
            return new SourcePrincipal(subject, "anchor-" + subject, PrincipalKind.PERSON, subject.toUpperCase(),
                    subject + "@example.org", null, subject.startsWith("staff") ? "Operations" : "Research", null,
                    null, null, null, null, manager);
        }
    }

    private ConfigurableApplicationContext start(String profiles) {
        String prefix = "chthonios.service.user.";
        return new SpringApplicationBuilder(Application.class, Fixtures.class).run(
                "--spring.config.location=optional:classpath:/", "--spring.profiles.active=" + profiles,
                "--spring.main.banner-mode=off", "--server.address=127.0.0.1", "--server.port=" + port,
                "--management.server.address=127.0.0.1", "--management.server.port=0",
                "--spring.artemis.embedded.data-directory=" + home, "--chthonios.home=" + home,
                "--chthonios.service.replyto.suffix=node.1", "--chthonios.cluster.passphrase=" + KEY,
                "--chthonios.service.http.url=" + origin, "--chthonios.service.iam.base-url=" + origin + "/iam",
                "--" + prefix + "client.id=reader", "--" + prefix + "client.secret=secret",
                "--" + prefix + "cache.secret=synthetic-secret", "--" + prefix + "cache.salt=synthetic-salt",
                "--" + prefix + "cache.iterations=1000",
                "--" + prefix + "directory.corp.type=fake", "--" + prefix + "directory.guests.type=fake",
                "--" + prefix + "directory.broken.type=fake",
                "--" + prefix + "realms.default.directory=corp", "--" + prefix + "realms.partner.directory=guests",
                "--" + prefix + "realms.down.directory=broken");
    }

    private HttpResponse<String> request(String path, String token, String body, String... extra) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(origin + path))
                .header(CORRELATION_ID, "trace").header(IAM_AUTH_SUBJECT, "forged")
                .header(IAM_AUTH_DETAILS, "{\"subject\":\"forged\",\"scopes\":[\"user:profile\"]}");
        if (token != null) request.header("Authorization", "Bearer " + token);
        if (extra.length > 0) request.headers(extra);
        if (body != null) request.POST(HttpRequest.BodyPublishers.ofString(body));
        try (var client = HttpClient.newHttpClient()) {
            var result = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
            assertFalse((result.headers().map() + result.body()).contains("forged"));
            assertFalse(result.body().contains("hidden"));
            return result;
        }
    }

    private Api api(String token, String path) throws Exception {
        var response = request(path, token, null);
        assertEquals(Integer.toString(response.statusCode()), response.headers().firstValue(USER_STATUS).orElseThrow());
        return new Api(response.statusCode(), response.statusCode() == 200 ? JSON.readTree(response.body()) : null);
    }

    private static List<String> subjects(JsonNode page) {
        var subjects = new ArrayList<String>();
        page.get("cards").forEach(card -> subjects.add(card.get("subject").stringValue()));
        return subjects;
    }

    @Test void confinesToCallerRealm(CapturedOutput output) throws Exception {
        try (var ignored = start("standalone")) {
            // Each route needs its own scope.
            var found = api("pat-directory", "/user/directory?q=ALI");
            assertEquals(200, found.status());
            assertEquals(List.of("alice"), subjects(found.body()));
            assertEquals(403, api("pat-profile", "/user/directory").status());
            assertEquals(403, api("pat-directory", "/user/profiles/bob").status());
            assertEquals("bob", api("pat-profile", "/user/profiles/bob").body().get("subject").stringValue());
            assertEquals(200, api("pat-directory", "/user/directory/facets").status());
            assertEquals(List.of("Operations", "Research"),
                    JSON.treeToValue(api("pat-directory", "/user/directory/facets").body().get("departments"),
                            List.class));
            assertEquals("bob", api("pat-directory", "/user/directory/cards/BOB").body().get("subject").stringValue());
            var tree = api("pat-directory", "/user/directory/tree?root=bob").body();
            assertEquals(31, tree.get("reports").size());
            assertEquals(200, api("pat-directory", "/user/directory/tree").status());
            assertEquals(404, api("pat-directory", "/user/directory/tree?root=svc-build").status());
            assertEquals(404, api("pat-directory", "/user/directory/cards/svc-build").status());
            assertEquals("service", api("pat-profile", "/user/profiles/svc-build").body().get("kind").stringValue());

            // Search defaults to 25 a page, takes facets, and bounds its paging.
            var first = api("pat-directory", "/user/directory").body();
            assertEquals(32, first.get("total").intValue());
            assertEquals(25, first.get("cards").size());
            var research = api("pat-directory", "/user/directory?department=Research&size=1&page=1").body();
            assertEquals(2, research.get("total").intValue());
            assertEquals(List.of("bob"), subjects(research));
            assertEquals(32, api("pat-directory", "/user/directory?q=&department=").body().get("total").intValue());
            for (String invalid : List.of("size=0", "size=101", "page=-1", "size=x", "q=a&q=b", "department=a&department=b")) {
                assertEquals(400, api("pat-directory", "/user/directory?" + invalid).status(), invalid);
            }
            assertEquals(400, api("pat-directory", "/user/directory/tree?root=a&root=b").status());

            // A partner caller sees only its realm: a default subject is unknown there, not forbidden.
            assertEquals(404, api("pat-partner", "/user/profiles/alice").status());
            assertEquals(404, api("pat-partner", "/user/directory/cards/alice").status());
            assertEquals(404, api("pat-partner", "/user/directory/tree?root=alice").status());
            assertEquals(List.of("carol"), subjects(api("pat-partner", "/user/directory").body()));
            assertEquals(200, api("pat-partner", "/user/profiles/carol").status());
            assertEquals(404, api("pat-profile", "/user/profiles/carol").status());
            assertEquals(404, api("pat-profile", "/user/profiles/nobody").status());

            // Self service: a person, never a client, and never anyone else's profile.
            assertEquals(403, api("pat-client", "/user/me").status());
            var me = api("pat-self-only", "/user/me");
            assertEquals(200, me.status());
            assertEquals("alice", me.body().get("subject").stringValue());
            assertEquals(List.of("engineers"), JSON.treeToValue(me.body().get("groups"), List.class));
            assertEquals("ok", me.body().at("/sections/0/status").stringValue());
            assertEquals(403, api("pat-self-only", "/user/profiles/bob").status());
            assertEquals(403, api("pat-self-only", "/user/directory").status());
            assertEquals("carol", api("pat-partner", "/user/me").body().get("subject").stringValue());

            // Tokens: missing, unknown, expired, or for more than this service.
            assertEquals(401, api(null, "/user/me").status());
            assertEquals(401, api("pat-unknown", "/user/me").status());
            assertEquals(401, api("pat-expired", "/user/me").status());
            assertEquals(403, api("pat-mixed", "/user/me").status());

            // A realm that has never loaded is unavailable, without disclosing why.
            assertEquals(503, api("pat-down", "/user/me").status());
            assertEquals(503, api("pat-down", "/user/directory").status());
            assertEquals(503, api("pat-down", "/user/profiles/alice").status());
            assertFalse(output.getAll().contains("hidden"));

            // Form bodies and repeated protocol headers are refused before anything reads them.
            assertEquals(415, request("/user/me", "pat-self-only", null,
                    "Content-Type", "application/x-www-form-urlencoded").statusCode());
            assertEquals(400, request("/user/me", "pat-self-only", null, IAM_TOKEN, "pat-self-only").statusCode());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"http", "http,standalone", "amq", "amq-exclusive-reply-to"})
    void sdkAcrossProfiles(String profiles) throws Exception {
        try (var server = start(profiles)) {
            var sdk = server.getBean(Users.class);
            var me = sdk.me(Map.of("Authorization", "Bearer pat-self-only", CORRELATION_ID, "test"));
            assertEquals(Map.of(USER_STATUS, "200", CORRELATION_ID, "test"), me.getHeaders());
            assertEquals("alice", me.getBody().subject());
            var directory = Map.of(IAM_TOKEN, "pat-directory");
            assertEquals(32, sdk.search(null, null, null, null, directory).getBody().total());
            assertEquals(List.of("alice"), sdk.search("ali", Map.of("department", "Research"), 0, 5, directory)
                    .getBody().cards().stream().map(card -> card.subject()).toList());
            assertEquals("bob", sdk.tree("bob", directory).getBody().card().subject());
            assertEquals("bob", sdk.card("bob", directory).getBody().subject());
            assertEquals(List.of("Operations", "Research"), sdk.facets(directory).getBody().departments());
            var partner = Map.of(IAM_TOKEN, "pat-partner");
            assertEquals("404", sdk.profile("alice", partner).getHeader(USER_STATUS));
            assertEquals("carol", sdk.profile("carol", partner).getBody().subject());
            assertEquals("403", sdk.me(Map.of(IAM_TOKEN, "pat-client")).getHeader(USER_STATUS));
            assertEquals("503", sdk.me(Map.of(IAM_TOKEN, "pat-down")).getHeader(USER_STATUS));
            assertEquals("401", sdk.me(Map.of()).getHeader(USER_STATUS));
        }
    }

    @Test void peerAndDirectCannotForgeIdentity() throws Exception {
        try (var server = start("http")) {
            assertEquals(401, request(PEER, null, "{}", IAM_TOKEN, "pat-self-only",
                    CLUSTER_PASSPHRASE, "wrong", USER_OPERATION, "me").statusCode());
            var peer = request(PEER, null, "{}", CLUSTER_PASSPHRASE, KEY, USER_OPERATION, "me");
            assertEquals(200, peer.statusCode());
            assertEquals("401", peer.headers().firstValue(USER_STATUS).orElseThrow());
            var relayed = request(PEER, null, "{}", CLUSTER_PASSPHRASE, KEY, USER_OPERATION, "me",
                    IAM_TOKEN, "pat-self-only");
            assertEquals("200", relayed.headers().firstValue(USER_STATUS).orElseThrow());
            assertEquals("alice", JSON.readTree(relayed.body()).get("subject").stringValue());
            var exchange = server.getBean(ProducerTemplate.class).request(
                    "direct:PRIVILEGED.QUEUE.SERVICE.USER.REQ.V1", input -> {
                        var message = input.getMessage();
                        message.setHeader(IAM_AUTH_SUBJECT, "alice");
                        message.setHeader(CORRELATION_ID, "trace");
                        message.setHeader(USER_OPERATION, "me");
                        message.setBody("{}");
                    });
            assertEquals(Map.of(CORRELATION_ID, "trace", USER_STATUS, "401"), exchange.getMessage().getHeaders());
            for (String invalid : List.of("{\"subject\":\"bob\",\"subject\":\"alice\"}",
                    "{\"subject\":\"bob\",\"realm\":\"partner\"}", "{\"subject\":\"bob\"} {}", "{\"subject\":1}")) {
                var refused = request(PEER, null, invalid, CLUSTER_PASSPHRASE, KEY, USER_OPERATION, "profile",
                        IAM_TOKEN, "pat-profile");
                assertEquals("400", refused.headers().firstValue(USER_STATUS).orElseThrow(), invalid);
            }
            var unknown = request(PEER, null, "{}", CLUSTER_PASSPHRASE, KEY, USER_OPERATION, "delete",
                    IAM_TOKEN, "pat-profile");
            assertEquals("400", unknown.headers().firstValue(USER_STATUS).orElseThrow());
        }
    }
}
