package org.chthonios.user.api;

import org.apache.camel.ProducerTemplate;
import org.chthonios.core.model.user.LinkView;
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
import org.chthonios.user.spi.SourcePrincipal;
import org.chthonios.user.spi.link.LinkCandidate;
import org.chthonios.user.spi.link.LinkMethod;
import org.chthonios.user.spi.link.LinkProvider;
import org.chthonios.user.spi.link.LinkProviderFactory;
import org.chthonios.user.store.LinkStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.util.TestSocketUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;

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
class LinkApiTest {
    private static final JsonMapper JSON = JsonMapper.shared();
    private static final String AUDIENCE = "https://service-user-v1.dev.chthonios.org";
    private static final String PEER = "/user/exchange/user";
    private static final String KEY = "peer-key";
    private static final String GET = "GET", PUT = "PUT", POST = "POST", DELETE = "DELETE";
    private static final String EXTERNAL = "ext-101";
    private static final String body101 = "{\"externalId\":\"" + EXTERNAL + "\"}";
    private static final String selfToken = "pat-self", adminToken = "pat-admin", partnerAdmin = "pat-partner-admin";
    private static final String profileToken = "pat-profile";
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
                        case selfToken -> "alice";
                        case adminToken -> "client:linker";
                        case partnerAdmin -> "carol";
                        case profileToken -> "bob";
                        default -> "";
                    };
                    String scopes = switch (token) {
                        case selfToken -> "user:self";
                        case profileToken -> "user:self user:profile";
                        default -> "user:links:admin";
                    };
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
                                    ? new DirectoryScan(List.of(person("alice"), person("bob"), new SourcePrincipal(
                                            "svc-build", "s", PrincipalKind.SERVICE, "Build", null, null, null, null,
                                            null, null, null, null, null)), List.of())
                                    : new DirectoryScan(List.of(person("carol")), List.of());
                        }
                    };
                }
            };
        }

        /** Offers administrator links and guesses one account per principal, which is never stored. */
        @Bean LinkProviderFactory fakeLinks() {
            return new LinkProviderFactory() {
                @Override public String type() { return "fake"; }
                @Override public LinkProvider create(SourceConfiguration config) {
                    return new LinkProvider() {
                        @Override public String name() { return config.name(); }
                        @Override public Set<LinkMethod> methods() { return Set.of(LinkMethod.ADMIN); }
                        @Override public JsonNode summary(String externalId) {
                            return JsonNodeFactory.instance.objectNode().put("name", "Linked");
                        }
                        @Override public List<LinkCandidate> match(SourcePrincipal principal) {
                            return List.of(new LinkCandidate("match-" + principal.subject(),
                                    JsonNodeFactory.instance.objectNode().put("name", "Guess")));
                        }
                    };
                }
            };
        }

        private static SourcePrincipal person(String subject) {
            return new SourcePrincipal(subject, "anchor-" + subject, PrincipalKind.PERSON, subject.toUpperCase(),
                    null, null, null, null, null, null, null, null, null);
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
                "--" + prefix + "realms.default.directory=corp", "--" + prefix + "realms.partner.directory=guests",
                "--" + prefix + "links.gitlab.type=fake",
                "--" + prefix + "realms.default.links=gitlab", "--" + prefix + "realms.partner.links=gitlab");
    }

    private HttpResponse<String> request(String method, String path, String token, String body, String... extra)
            throws Exception {
        var request = HttpRequest.newBuilder(URI.create(origin + path))
                .header(CORRELATION_ID, "trace").header(IAM_AUTH_SUBJECT, "forged")
                .header(IAM_AUTH_DETAILS, "{\"subject\":\"forged\",\"scopes\":[\"user:links:admin\"]}");
        if (token != null) request.header("Authorization", "Bearer " + token);
        if (body != null && !List.of(extra).contains("Content-Type")) {
            request.header("Content-Type", "application/json");
        }
        if (extra.length > 0) request.headers(extra);
        request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body));
        try (var client = HttpClient.newHttpClient()) {
            var result = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
            assertFalse((result.headers().map() + result.body()).contains("forged"));
            return result;
        }
    }

    private Api api(String token, String method, String path, String body) throws Exception {
        var response = request(method, path, token, body);
        assertEquals(Integer.toString(response.statusCode()), response.headers().firstValue(USER_STATUS).orElseThrow());
        // A link reply never carries an external ID, not even the one the caller just asserted.
        assertFalse(response.body().contains(EXTERNAL), path);
        return new Api(response.statusCode(), response.body());
    }

    private Api api(String token, String method, String path) throws Exception {
        return api(token, method, path, null);
    }

    @Test void linkAccess(CapturedOutput output) throws Exception {
        try (var server = start("http")) {
            // A person lists their own links, and cannot change anyone's, their own included.
            var none = api(selfToken, GET, "/user/me/links");
            assertEquals(200, none.status());
            assertEquals(0, none.body().size());
            assertEquals(403, api(selfToken, PUT, "/user/links/alice/gitlab", body101).status());
            assertEquals(403, api(selfToken, POST, "/user/links/alice/gitlab/suspend").status());
            assertEquals(403, api(selfToken, DELETE, "/user/links/alice/gitlab").status());
            assertEquals(403, api("pat-admin", GET, "/user/me/links").status());
            assertEquals(401, api(null, PUT, "/user/links/alice/gitlab", body101).status());

            // An administrator asserts; another subject's claim on the same account conflicts.
            var asserted = api(adminToken, PUT, "/user/links/alice/gitlab", body101);
            assertEquals(200, asserted.status());
            assertEquals("verified", asserted.body().get("status").stringValue());
            assertEquals("admin", asserted.body().get("method").stringValue());
            assertEquals(409, api(adminToken, PUT, "/user/links/bob/gitlab", body101).status());
            assertEquals(200, api(adminToken, PUT, "/user/links/ALICE/gitlab", body101).status());

            // Every change stays in the caller's realm: elsewhere the subject is unknown, not forbidden.
            assertEquals(404, api(partnerAdmin, PUT, "/user/links/alice/gitlab", body101).status());
            assertEquals(404, api(partnerAdmin, POST, "/user/links/alice/gitlab/suspend").status());
            assertEquals(404, api(partnerAdmin, DELETE, "/user/links/alice/gitlab").status());
            assertEquals(404, api(adminToken, PUT, "/user/links/nobody/gitlab", body101).status());
            assertEquals(404, api(adminToken, PUT, "/user/links/alice/jira", body101).status());
            assertEquals(404, api(adminToken, POST, "/user/links/bob/gitlab/suspend").status());

            var mine = api(selfToken, GET, "/user/me/links").body();
            assertEquals(1, mine.size());
            assertEquals("gitlab", mine.get(0).get("instance").stringValue());
            assertEquals("verified", mine.get(0).get("status").stringValue());

            // Owner links: a service account's owner is a person of the realm.
            assertEquals("verified", api(adminToken, PUT, "/user/links/svc-build/owner", "{\"externalId\":\"alice\"}")
                    .body().get("status").stringValue());
            assertEquals(400, api(adminToken, PUT, "/user/links/alice/owner", "{\"externalId\":\"bob\"}").status());

            // Bodies hold exactly one non-blank externalId within the size limit.
            for (String invalid : List.of("", "{}", "[]", "{\"externalId\":1}", "{\"externalId\":\" \"}",
                    "{\"externalId\":\"a\",\"externalId\":\"b\"}", "{\"externalId\":\"a\",\"subject\":\"bob\"}",
                    "{\"externalId\":\"a\"} {}", "{\"externalId\":\"" + "x".repeat(64 * 1024) + "\"}",
                    // IDs the instance does not accept: padded, with control characters, or too long to index.
                    "{\"externalId\":\" 101\"}", "{\"externalId\":\"101\\n\"}",
                    "{\"externalId\":\"" + "x".repeat(4096) + "\"}")) {
                assertEquals(400, api(adminToken, PUT, "/user/links/bob/gitlab", invalid).status(),
                        invalid.length() > 80 ? "oversized" : invalid);
            }
            assertEquals(415, request(PUT, "/user/links/bob/gitlab", adminToken, body101,
                    "Content-Type", "application/x-www-form-urlencoded").statusCode());

            // Suspend and revoke; a revoked account is free for someone else.
            assertEquals("suspended", api(adminToken, POST, "/user/links/alice/gitlab/suspend").body()
                    .get("status").stringValue());
            assertEquals("suspended", api(selfToken, GET, "/user/me/links").body().get(0).get("status").stringValue());
            assertEquals(409, api(adminToken, PUT, "/user/links/bob/gitlab", body101).status());
            assertEquals("revoked", api(adminToken, DELETE, "/user/links/alice/gitlab").body()
                    .get("status").stringValue());
            assertEquals(0, api(selfToken, GET, "/user/me/links").body().size());
            assertEquals(400, api(adminToken, POST, "/user/links/alice/gitlab/suspend").status());
            assertEquals(200, api(adminToken, PUT, "/user/links/bob/gitlab", body101).status());

            // Unverified matches only for user:profile holders, whose own profile shows them too.
            var full = api(profileToken, GET, "/user/profiles/alice").body();
            assertEquals("match-alice", full.at("/unverified/0/externalId").stringValue());
            assertEquals("unverified", full.at("/unverified/0/label").stringValue());
            assertEquals("match-bob", api(profileToken, GET, "/user/me").body().at("/unverified/0/externalId")
                    .stringValue());
            var self = api(selfToken, GET, "/user/me");
            assertEquals(200, self.status());
            assertEquals(0, self.body().get("unverified").size());
            assertFalse(self.text().contains("match-"));

            // The SDK carries the same operations.
            var sdk = server.getBean(Users.class);
            var admin = Map.of(IAM_TOKEN, adminToken);
            assertEquals("verified", sdk.assertLink("alice", "gitlab", "ext-202", admin).getBody().status());
            assertEquals("409", sdk.assertLink("bob", "gitlab", "ext-202", admin).getHeader(USER_STATUS));
            assertEquals("suspended", sdk.suspendLink("alice", "gitlab", admin).getBody().status());
            assertEquals(List.of("gitlab"), List.of(sdk.links(Map.of(IAM_TOKEN, selfToken)).getBody()).stream()
                    .map(LinkView::instance).toList());
            assertEquals("revoked", sdk.revokeLink("alice", "gitlab", admin).getBody().status());
            assertEquals("403", sdk.revokeLink("bob", "gitlab", Map.of(IAM_TOKEN, selfToken)).getHeader(USER_STATUS));

            // A bus or peer call with forged identity headers and no token is refused and changes nothing.
            var store = server.getBean(LinkStore.class);
            var exchange = server.getBean(ProducerTemplate.class).request(
                    "direct:PRIVILEGED.QUEUE.SERVICE.USER.REQ.V1", input -> {
                        var message = input.getMessage();
                        message.setHeader(IAM_AUTH_SUBJECT, "client:linker");
                        message.setHeader(IAM_AUTH_DETAILS, "{\"scopes\":[\"user:links:admin\"]}");
                        message.setHeader(CORRELATION_ID, "trace");
                        message.setHeader(USER_OPERATION, "revokeLink");
                        message.setBody("{\"subject\":\"bob\",\"instance\":\"gitlab\"}");
                    });
            assertEquals(Map.of(CORRELATION_ID, "trace", USER_STATUS, "401"), exchange.getMessage().getHeaders());
            var peer = request(POST, PEER, null, "{\"subject\":\"bob\",\"instance\":\"gitlab\"}",
                    CLUSTER_PASSPHRASE, KEY, USER_OPERATION, "suspendLink");
            assertEquals("401", peer.headers().firstValue(USER_STATUS).orElseThrow());
            assertEquals("verified", store.find("default", "bob", "gitlab").orElseThrow().status());
            var relayed = request(POST, PEER, null, "{\"subject\":\"bob\",\"instance\":\"gitlab\"}",
                    CLUSTER_PASSPHRASE, KEY, USER_OPERATION, "suspendLink", IAM_TOKEN, adminToken);
            assertEquals("200", relayed.headers().firstValue(USER_STATUS).orElseThrow());
            var extra = request(POST, PEER, null, "{\"subject\":\"bob\",\"instance\":\"gitlab\",\"realm\":\"partner\"}",
                    CLUSTER_PASSPHRASE, KEY, USER_OPERATION, "revokeLink", IAM_TOKEN, adminToken);
            assertEquals("400", extra.headers().firstValue(USER_STATUS).orElseThrow());
            assertEquals("suspended", store.find("default", "bob", "gitlab").orElseThrow().status());

            assertFalse(output.getAll().contains(EXTERNAL));
            assertFalse(output.getAll().contains("ext-202"));
        }
    }
}
