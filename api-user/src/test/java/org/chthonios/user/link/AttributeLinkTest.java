package org.chthonios.user.link;

import org.chthonios.core.sdk.Iam;
import org.chthonios.user.Application;
import org.chthonios.user.directory.DirectorySnapshot;
import org.chthonios.user.directory.SnapshotCache;
import org.chthonios.user.spi.DirectoryScan;
import org.chthonios.user.spi.DirectorySource;
import org.chthonios.user.spi.DirectorySourceFactory;
import org.chthonios.user.spi.PrincipalKind;
import org.chthonios.user.spi.SourceConfiguration;
import org.chthonios.user.spi.SourcePrincipal;
import org.chthonios.user.spi.link.LinkMethod;
import org.chthonios.user.spi.link.LinkProvider;
import org.chthonios.user.spi.link.LinkProviderFactory;
import org.chthonios.user.spi.link.LinkUnavailableException;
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
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.chthonios.core.bus.Headers.USER_STATUS;
import static org.junit.jupiter.api.Assertions.*;

/** A person links the account the identity provider vouches for, over {@code POST /user/me/links/{instance}/attribute}. */
@Isolated
@ExtendWith(OutputCaptureExtension.class)
class AttributeLinkTest {
    private static final JsonMapper JSON = JsonMapper.shared();
    private static final String AUDIENCE = "https://service-user-v1.dev.chthonios.org";
    private static final String OID = "0f8fad5b-d9cb-469f-a165-70867728950e";
    /** Each token's subject, spelt as IAM spells it, which need not be how the directory does. */
    private static final Map<String, String> SUBJECTS = Map.of("pat-alice", "alice", "pat-bob", "bob",
            "pat-gina", "gina", "pat-erin", "erin", "pat-stray", "stray", "pat-linker", "client:linker");
    @TempDir Path home;
    private final int port = TestSocketUtils.findAvailableTcpPort();
    private final String origin = "http://127.0.0.1:" + port;

    static class Fixtures {
        /** Every realm and subject the provider was asked about. */
        static final List<String> ASKED = Collections.synchronizedList(new ArrayList<>());

        @Bean @Primary Iam localIam() {
            return new Iam() {
                @Override public Reply call(String realm, String op, String auth, Map<String, ?> parameters) {
                    String subject = SUBJECTS.get((String) parameters.get("token"));
                    boolean active = realm.equals("default") && op.equals("introspect") && subject != null;
                    var body = JSON.createObjectNode().put("active", active);
                    if (active) {
                        body.put("sub", subject).put("exp", System.currentTimeMillis() / 1000 + 300)
                                .put("scope", "user:self");
                        body.putArray("aud").add(AUDIENCE);
                    }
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
                            return new DirectoryScan(List.of(person("Alice"), person("bob"), person("gina"),
                                    person("erin")), List.of());
                        }
                    };
                }
            };
        }

        /** {@code teams} vouches for alice and bob with one account; {@code gitlab} takes administrator links only. */
        @Bean LinkProviderFactory fakeLinks() {
            return new LinkProviderFactory() {
                @Override public String type() { return "fake"; }
                @Override public LinkProvider create(SourceConfiguration config) {
                    boolean vouches = config.name().equals("teams");
                    return new LinkProvider() {
                        @Override public String name() { return config.name(); }
                        @Override public Set<LinkMethod> methods() {
                            return vouches ? Set.of(LinkMethod.ADMIN, LinkMethod.ATTRIBUTE) : Set.of(LinkMethod.ADMIN);
                        }
                        @Override public String canonical(String externalId) {
                            return LinkProvider.super.canonical(externalId).toLowerCase(java.util.Locale.ROOT);
                        }
                        @Override public JsonNode summary(String externalId) {
                            return JsonNodeFactory.instance.objectNode();
                        }
                        @Override public Optional<String> attribute(String realm, String subject)
                                throws LinkUnavailableException {
                            ASKED.add(realm + "/" + subject);
                            return switch (subject) {
                                case "alice", "bob" -> Optional.of(OID.toUpperCase(java.util.Locale.ROOT));
                                case "erin" -> throw new LinkUnavailableException("IAM could not be reached");
                                default -> Optional.empty();
                            };
                        }
                    };
                }
            };
        }

        private static SourcePrincipal person(String subject) {
            return new SourcePrincipal(subject, "anchor-" + subject, PrincipalKind.PERSON, subject,
                    subject + "@example.org", null, null, null, null, null, null, null, null);
        }
    }

    private ConfigurableApplicationContext start() {
        String prefix = "chthonios.service.user.";
        return new SpringApplicationBuilder(Application.class, Fixtures.class).run(
                "--spring.config.location=optional:classpath:/", "--spring.profiles.active=http",
                "--spring.main.banner-mode=off", "--server.address=127.0.0.1", "--server.port=" + port,
                "--management.server.address=127.0.0.1", "--management.server.port=0",
                "--spring.artemis.embedded.data-directory=" + home, "--chthonios.home=" + home,
                "--chthonios.service.replyto.suffix=node.1", "--chthonios.cluster.passphrase=peer-key",
                "--chthonios.service.http.url=" + origin, "--chthonios.service.iam.base-url=" + origin + "/iam",
                "--" + prefix + "client.id=reader", "--" + prefix + "client.secret=secret",
                "--" + prefix + "cache.secret=synthetic-secret", "--" + prefix + "cache.salt=synthetic-salt",
                "--" + prefix + "cache.iterations=1000",
                "--" + prefix + "directory.corp.type=fake", "--" + prefix + "realms.default.directory=corp",
                "--" + prefix + "links.teams.type=fake", "--" + prefix + "links.gitlab.type=fake",
                "--" + prefix + "realms.default.links=teams,gitlab");
    }

    private HttpResponse<String> link(String token, String instance) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(origin + "/user/me/links/" + instance + "/attribute"))
                .POST(HttpRequest.BodyPublishers.noBody());
        if (token != null) request.header("Authorization", "Bearer " + token);
        try (var client = HttpClient.newHttpClient()) {
            var response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
            assertFalse(response.body().toLowerCase(java.util.Locale.ROOT).contains(OID));
            return response;
        }
    }

    @Test void linkByVouchedOid(CapturedOutput output) throws Exception {
        Fixtures.ASKED.clear();
        try (var server = start()) {
            var store = server.getBean(LinkStore.class);

            // alice links herself with the account her sign-in vouches for, under the directory's spelling of her.
            var linked = link("pat-alice", "teams");
            assertEquals(200, linked.statusCode());
            var view = JSON.readTree(linked.body());
            assertEquals("teams", view.get("instance").stringValue());
            assertEquals("attribute", view.get("method").stringValue());
            assertEquals("verified", view.get("status").stringValue());
            var stored = store.find("default", "alice", "teams").orElseThrow();
            assertEquals("Alice", stored.subject());
            assertEquals(OID, stored.externalId());
            assertEquals("attribute", stored.method());
            assertEquals("verified", stored.status());
            assertEquals("Alice", stored.assertedBy());
            assertEquals("corp:anchor-Alice", stored.anchor());
            assertEquals(List.of("default/alice"), List.copyOf(Fixtures.ASKED), "asked for the token's own subject");
            assertEquals(200, link("pat-alice", "teams").statusCode(), "linking again re-verifies");

            // A suspended link is re-verified by its own subject, whoever suspended it.
            server.getBean(LinkService.class).suspend("default", "alice", "teams", "admin");
            assertEquals("suspended", store.find("default", "alice", "teams").orElseThrow().status());
            var again = link("pat-alice", "teams");
            assertEquals(200, again.statusCode());
            assertEquals("verified", JSON.readTree(again.body()).get("status").stringValue());
            assertEquals("verified", store.find("default", "alice", "teams").orElseThrow().status());

            // gina signed in only through Google, so IAM vouches for nothing.
            var none = link("pat-gina", "teams");
            assertEquals(409, none.statusCode());
            assertEquals("409", none.headers().firstValue(USER_STATUS).orElseThrow());
            assertEquals("{\"code\":\"no-vouched-identity\"}", none.body());
            assertTrue(store.find("default", "gina", "teams").isEmpty());

            // An account another subject holds is refused as for every other method.
            var taken = link("pat-bob", "teams");
            assertEquals(409, taken.statusCode());
            assertEquals("{}", taken.body());
            assertTrue(store.find("default", "bob", "teams").isEmpty());

            // An outage at IAM stores nothing.
            assertEquals(503, link("pat-erin", "teams").statusCode());
            assertTrue(store.find("default", "erin", "teams").isEmpty());

            // Instances without attribute links, unknown ones, and subjects outside the directory.
            int asked = Fixtures.ASKED.size();
            assertEquals(400, link("pat-bob", "gitlab").statusCode());
            assertEquals(404, link("pat-bob", "jira").statusCode());
            assertEquals(404, link("pat-stray", "teams").statusCode());
            assertEquals(401, link(null, "teams").statusCode());
            assertEquals(403, link("pat-linker", "teams").statusCode(), "a client is nobody to link");
            assertEquals(asked, Fixtures.ASKED.size(), "refused before the provider is asked");

            assertEquals(1, store.events("default").stream().map(e -> e.subject().toLowerCase(java.util.Locale.ROOT))
                    .distinct().count(), "only alice's link was ever written");
            assertFalse(output.getAll().toLowerCase(java.util.Locale.ROOT).contains(OID));
        }
    }

    @Test void aRevokedLinkIsLinkedAgainBySubject() throws Exception {
        try (var server = start()) {
            var store = server.getBean(LinkStore.class);
            assertEquals(200, link("pat-alice", "teams").statusCode());

            // An administrator revokes the link, which frees the account.
            server.getBean(LinkService.class).revoke("default", "alice", "teams", "admin");
            assertEquals("revoked", store.find("default", "alice", "teams").orElseThrow().status());

            // Its subject can link again by attribute.
            var again = link("pat-alice", "teams");
            assertEquals(200, again.statusCode());
            assertEquals("verified", JSON.readTree(again.body()).get("status").stringValue());
            var stored = store.find("default", "alice", "teams").orElseThrow();
            assertEquals("verified", stored.status());
            assertEquals("attribute", stored.method());
            assertEquals(OID, stored.externalId());
        }
    }
}
