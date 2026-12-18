package org.chthonios.user.api;

import org.chthonios.core.sdk.Iam;
import org.chthonios.core.sdk.Users;
import org.chthonios.user.Application;
import org.chthonios.user.directory.DirectorySnapshot;
import org.chthonios.user.directory.SnapshotCache;
import org.chthonios.user.link.GroupLinkService;
import org.chthonios.user.spi.DirectoryScan;
import org.chthonios.user.spi.DirectorySource;
import org.chthonios.user.spi.DirectorySourceFactory;
import org.chthonios.user.spi.PrincipalKind;
import org.chthonios.user.spi.SourceConfiguration;
import org.chthonios.user.spi.SourceGroup;
import org.chthonios.user.spi.SourcePrincipal;
import org.chthonios.user.spi.link.DeliveryAddress;
import org.chthonios.user.spi.link.LinkMethod;
import org.chthonios.user.spi.link.LinkProvider;
import org.chthonios.user.spi.link.LinkProviderFactory;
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
class GroupLinkApiTest {
    private static final JsonMapper JSON = JsonMapper.shared();
    private static final String AUDIENCE = "https://service-user-v1.dev.chthonios.org";
    private static final String TARGET = "#secret-room";
    private static final String BODY = "{\"target\":\"" + TARGET + "\"}";
    private static final String PATH = "/user/groups/all-staff/links/chat";
    private static final String selfToken = "pat-self", adminToken = "pat-admin", partnerAdmin = "pat-partner-admin";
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
                        default -> "";
                    };
                    String scopes = token.equals(selfToken) ? "user:self" : "user:links:admin";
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
                                    ? new DirectoryScan(List.of(person("alice")), List.of(
                                            new SourceGroup("all-staff", "all@corp.test", Set.of("alice"))))
                                    : new DirectoryScan(List.of(person("carol")), List.of());
                        }
                    };
                }
            };
        }

        /** Posts to rooms, which are the targets that start with a hash. */
        @Bean LinkProviderFactory fakeLinks() {
            return new LinkProviderFactory() {
                @Override public String type() { return "fake"; }
                @Override public LinkProvider create(SourceConfiguration config) {
                    return new LinkProvider() {
                        @Override public String name() { return config.name(); }
                        @Override public Set<LinkMethod> methods() { return Set.of(LinkMethod.ADMIN); }
                        @Override public JsonNode summary(String externalId) {
                            return JsonNodeFactory.instance.objectNode();
                        }
                        @Override public Optional<DeliveryAddress> channel(String target) {
                            return config.name().equals("chat") && target.startsWith("#")
                                    ? Optional.of(new DeliveryAddress("im", "chat", target)) : Optional.empty();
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

    private HttpResponse<String> request(String method, String path, String token, String body, String... extra)
            throws Exception {
        var request = HttpRequest.newBuilder(URI.create(origin + path)).header(CORRELATION_ID, "trace");
        if (token != null) request.header("Authorization", "Bearer " + token);
        if (body != null && !List.of(extra).contains("Content-Type")) request.header("Content-Type", "application/json");
        if (extra.length > 0) request.headers(extra);
        request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body));
        try (var client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    private Api api(String token, String method, String path, String body) throws Exception {
        var response = request(method, path, token, body);
        assertEquals(Integer.toString(response.statusCode()), response.headers().firstValue(USER_STATUS).orElseThrow());
        // A reply never carries the target, not even the one the caller just asserted.
        assertFalse(response.body().contains(TARGET), path);
        return new Api(response.statusCode(), response.body());
    }

    @Test void groupLinkAccess(CapturedOutput output) throws Exception {
        String prefix = "chthonios.service.user.";
        try (var server = new SpringApplicationBuilder(Application.class, Fixtures.class).run(
                "--spring.config.location=optional:classpath:/", "--spring.profiles.active=http",
                "--spring.main.banner-mode=off", "--server.address=127.0.0.1", "--server.port=" + port,
                "--management.server.address=127.0.0.1", "--management.server.port=0",
                "--spring.artemis.embedded.data-directory=" + home, "--chthonios.home=" + home,
                "--chthonios.service.replyto.suffix=node.1", "--chthonios.cluster.passphrase=peer-key",
                "--chthonios.service.http.url=" + origin, "--chthonios.service.iam.base-url=" + origin + "/iam",
                "--" + prefix + "client.id=reader", "--" + prefix + "client.secret=secret",
                "--" + prefix + "cache.secret=synthetic-secret", "--" + prefix + "cache.salt=synthetic-salt",
                "--" + prefix + "cache.iterations=1000",
                "--" + prefix + "directory.corp.type=fake", "--" + prefix + "directory.guests.type=fake",
                "--" + prefix + "realms.default.directory=corp", "--" + prefix + "realms.partner.directory=guests",
                "--" + prefix + "links.chat.type=fake", "--" + prefix + "links.plain.type=fake",
                "--" + prefix + "realms.default.links=chat,plain", "--" + prefix + "realms.partner.links=chat")) {
            // Only user:links:admin may change a group's channels.
            assertEquals(403, api(selfToken, "PUT", PATH, BODY).status());
            assertEquals(403, api(selfToken, "DELETE", PATH, null).status());
            assertEquals(401, api(null, "PUT", PATH, BODY).status());

            var asserted = api(adminToken, "PUT", PATH, BODY);
            assertEquals(200, asserted.status());
            assertEquals("chat", asserted.body().get("instance").stringValue());
            var channels = server.getBean(GroupLinkService.class).channels("default", "all-staff");
            assertEquals(List.of("mail", "im"), channels.stream().map(c -> c.transport()).toList());
            assertEquals(TARGET, channels.get(1).target());

            // Unknown group or instance is 404, also in another realm; no address for the target is 400.
            assertEquals(404, api(adminToken, "PUT", "/user/groups/ghosts/links/chat", BODY).status());
            assertEquals(404, api(adminToken, "PUT", "/user/groups/all-staff/links/jira", BODY).status());
            assertEquals(404, api(partnerAdmin, "PUT", PATH, BODY).status());
            assertEquals(400, api(adminToken, "PUT", "/user/groups/all-staff/links/plain", BODY).status());
            assertEquals(400, api(adminToken, "PUT", "/user/groups/all-staff/links/owner", BODY).status());
            assertEquals(400, api(adminToken, "PUT", PATH, "{\"target\":\"no-hash\"}").status());

            // Bodies hold exactly one acceptable target within the size limit.
            for (String invalid : List.of("", "{}", "[]", "{\"target\":1}", "{\"target\":\" \"}",
                    "{\"target\":\"#a\",\"target\":\"#b\"}", "{\"target\":\"#a\",\"group\":\"x\"}",
                    "{\"target\":\"#a\"} {}", "{\"target\":\" #a\"}", "{\"target\":\"#a\\n\"}",
                    "{\"target\":\"#" + "x".repeat(255) + "\"}", "{\"target\":\"#" + "x".repeat(64 * 1024) + "\"}")) {
                assertEquals(400, api(adminToken, "PUT", PATH, invalid).status(),
                        invalid.length() > 80 ? "oversized" : invalid);
            }
            assertEquals(415, request("PUT", PATH, adminToken, BODY, "Content-Type",
                    "application/x-www-form-urlencoded").statusCode());

            // Remove: once, then it is gone; another realm cannot remove it.
            assertEquals(404, api(partnerAdmin, "DELETE", PATH, null).status());
            assertEquals(200, api(adminToken, "DELETE", PATH, null).status());
            assertEquals(404, api(adminToken, "DELETE", PATH, null).status());
            assertEquals(1, server.getBean(GroupLinkService.class).channels("default", "all-staff").size());

            // The SDK carries the same operations.
            var sdk = server.getBean(Users.class);
            var admin = Map.of(IAM_TOKEN, adminToken);
            assertEquals("chat", sdk.assertGroupLink("all-staff", "chat", TARGET, admin).getBody().instance());
            assertEquals("400", sdk.assertGroupLink("all-staff", "plain", TARGET, admin).getHeader(USER_STATUS));
            assertEquals("chat", sdk.removeGroupLink("all-staff", "chat", admin).getBody().instance());
            assertEquals("404", sdk.removeGroupLink("all-staff", "chat", admin).getHeader(USER_STATUS));
            assertEquals("403", sdk.removeGroupLink("all-staff", "chat", Map.of(IAM_TOKEN, selfToken))
                    .getHeader(USER_STATUS));

            assertFalse(output.getAll().contains(TARGET));
        }
    }
}
