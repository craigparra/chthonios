package org.chthonios.user.api;

import org.apache.camel.ProducerTemplate;
import org.chthonios.core.model.user.ChannelChoice;
import org.chthonios.core.model.user.TypePreference;
import org.chthonios.core.model.user.UserPreferences;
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

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.chthonios.core.bus.Headers.*;
import static org.junit.jupiter.api.Assertions.*;

@Isolated
@ExtendWith(OutputCaptureExtension.class)
class PreferenceApiTest {
    private static final JsonMapper JSON = JsonMapper.shared();
    private static final String AUDIENCE = "https://service-user-v1.dev.chthonios.org";
    private static final String PEER = "/user/exchange/user";
    private static final String KEY = "peer-key";
    private static final String GET = "GET", PUT = "PUT", DELETE = "DELETE", POST = "POST";
    private static final String ME = "/user/me/preferences";
    private static final String alice = "pat-alice", bob = "pat-bob", client = "pat-client", profile = "pat-profile",
            ghost = "pat-ghost";
    private static final String MAIL = "{\"types\":{\"inbox/message\":{\"channels\":[{\"transport\":\"mail\"}],"
            + "\"optOut\":false}}}";
    private static final String IM = "{\"types\":{\"inbox/*\":{\"channels\":[{\"transport\":\"im\","
            + "\"provider\":\"slack\"}],\"optOut\":false}}}";
    @TempDir Path home;
    private final int port = TestSocketUtils.findAvailableTcpPort();
    private final String origin = "http://127.0.0.1:" + port;

    record Api(int status, String text, String etag) {
        JsonNode body() { return JSON.readTree(text); }
    }

    static class Fixtures {
        @Bean @Primary Iam localIam() {
            return new Iam() {
                @Override public Reply call(String realm, String op, String auth, Map<String, ?> parameters) {
                    String token = (String) parameters.get("token");
                    var inactive = new Reply(200, JSON.createObjectNode().put("active", false));
                    if (!realm.equals("default") || !op.equals("introspect")
                            || !Iam.basic("reader", "secret").equals(auth)) return inactive;
                    String subject = switch (token) {
                        case alice -> "alice";
                        case bob -> "bob";
                        case client -> "client:linker";
                        case profile -> "alice";
                        case ghost -> "ghost";
                        default -> "";
                    };
                    String scopes = token.equals(profile) || token.equals(client) ? "user:profile" : "user:self";
                    if (token.equals(client)) scopes = "user:self user:profile";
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
                            return new DirectoryScan(List.of(person("alice"), person("bob")), List.of());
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

    private ConfigurableApplicationContext start() {
        String prefix = "chthonios.service.user.";
        return new SpringApplicationBuilder(Application.class, Fixtures.class).run(
                "--spring.config.location=optional:classpath:/", "--spring.profiles.active=http",
                "--spring.main.banner-mode=off", "--server.address=127.0.0.1", "--server.port=" + port,
                "--management.server.address=127.0.0.1", "--management.server.port=0",
                "--spring.artemis.embedded.data-directory=" + home, "--chthonios.home=" + home,
                "--chthonios.service.replyto.suffix=node.1", "--chthonios.cluster.passphrase=" + KEY,
                "--chthonios.service.http.url=" + origin, "--chthonios.service.iam.base-url=" + origin + "/iam",
                "--" + prefix + "client.id=reader", "--" + prefix + "client.secret=secret",
                "--" + prefix + "cache.secret=synthetic-secret", "--" + prefix + "cache.salt=synthetic-salt",
                "--" + prefix + "cache.iterations=1000",
                "--" + prefix + "directory.corp.type=fake", "--" + prefix + "realms.default.directory=corp");
    }

    private HttpResponse<String> request(String method, String path, String token, String body, String... extra)
            throws Exception {
        var request = HttpRequest.newBuilder(URI.create(origin + path)).header(CORRELATION_ID, "trace");
        if (token != null) request.header("Authorization", "Bearer " + token);
        if (body != null) request.header("Content-Type", "application/json");
        if (extra.length > 0) request.headers(extra);
        request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body));
        try (var http = HttpClient.newHttpClient()) {
            return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    private Api api(String token, String method, String body, String... extra) throws Exception {
        var response = request(method, ME, token, body, extra);
        assertEquals(Integer.toString(response.statusCode()), response.headers().firstValue(USER_STATUS).orElseThrow());
        return new Api(response.statusCode(), response.body(), response.headers().firstValue("ETag").orElse(null));
    }

    @Test void selfOnlyAndConditional(CapturedOutput output) throws Exception {
        try (var server = start()) {
            // Nothing stored: defaults at version 0.
            var empty = api(alice, GET, null);
            assertEquals(200, empty.status());
            assertEquals("\"0\"", empty.etag());
            assertEquals(0, empty.body().get("types").size());
            assertEquals(0, empty.body().get("version").asInt());

            // A write needs If-Match: 428 without it, 412 for anything but one quoted decimal version.
            assertEquals(428, api(alice, PUT, MAIL).status());
            for (String invalid : List.of("\"1\"", "W/\"0\"", "*", "0", "\"0\", \"1\"", "\"-0\"", "\"00\"", "\"\"",
                    "\"0\"x", "\"" + "9".repeat(30) + "\"")) {
                assertEquals(412, api(alice, PUT, MAIL, "If-Match", invalid).status(), invalid);
            }
            assertEquals(0, api(alice, GET, null).body().get("version").asInt());

            var first = api(alice, PUT, MAIL, "If-Match", "\"0\"");
            assertEquals(200, first.status());
            assertEquals("\"1\"", first.etag());
            assertEquals(1, first.body().get("version").asInt());
            assertEquals("mail", first.body().at("/types/inbox~1message/channels/0/transport").stringValue());
            var read = api(alice, GET, null);
            assertEquals("\"1\"", read.etag());
            assertEquals(first.body(), read.body());
            // Another person's document is separate.
            assertEquals("\"0\"", api(bob, GET, null).etag());

            // A stale version conflicts and changes nothing.
            assertEquals(412, api(alice, PUT, IM, "If-Match", "\"0\"").status());
            assertEquals("\"1\"", api(alice, GET, null).etag());
            var second = api(alice, PUT, IM, "If-Match", "\"1\"");
            assertEquals("\"2\"", second.etag());
            assertEquals("slack", second.body().at("/types/inbox~1*/channels/0/provider").stringValue());
            assertEquals(1, second.body().get("types").size());

            // Bodies the rules refuse are 400, and never echoed.
            for (String invalid : List.of("", "{}", "[]", "null", "{\"types\":[]}", "{\"types\":null}",
                    "{\"types\":{},\"version\":9}", "{\"types\":{},\"types\":{}}", "{\"types\":{}} {}",
                    "{\"types\":{\"SECRET/x\":{\"channels\":[],\"optOut\":true}}}",
                    "{\"types\":{\"a/b\":null}}", "{\"types\":{\"a/b\":{\"channels\":[null],\"optOut\":false}}}",
                    "{\"types\":{\"a/b\":{\"channels\":[{\"transport\":\"SECRET\"}],\"optOut\":false}}}",
                    "{\"types\":{\"a/b\":{\"channels\":[{\"transport\":\"mail\"},{\"transport\":\"mail\"}]}}}",
                    "{\"types\":{\"a/b\":{\"channels\":[],\"optOut\":false,\"extra\":1}}}",
                    "{\"types\":{\"a/b\":{\"channels\":[],\"optOut\":false}},\"padding\":\"" + "x".repeat(64 * 1024)
                            + "\"}")) {
                var refused = api(alice, PUT, invalid, "If-Match", "\"2\"");
                assertEquals(400, refused.status(), invalid.length() > 80 ? "oversized" : invalid);
                assertFalse(refused.text().contains("SECRET"));
            }
            assertEquals("\"2\"", api(alice, GET, null).etag());

            // Reset returns to defaults at the next version: versions never repeat, so a device still holding an
            // earlier one cannot overwrite after another device resets and writes again.
            var reset = api(alice, DELETE, null);
            assertEquals(200, reset.status());
            assertEquals("\"3\"", reset.etag());
            assertEquals(0, reset.body().get("types").size());
            assertEquals(3, reset.body().get("version").asInt());
            assertEquals("\"3\"", api(alice, GET, null).etag());
            assertEquals(412, api(alice, PUT, MAIL, "If-Match", "\"2\"").status());
            assertEquals(412, api(alice, PUT, MAIL, "If-Match", "\"0\"").status());
            assertEquals("\"4\"", api(alice, PUT, MAIL, "If-Match", "\"3\"").etag());
            assertEquals("\"5\"", api(alice, PUT, IM, "If-Match", "\"4\"").etag());
            assertEquals("\"6\"", api(alice, PUT, MAIL, "If-Match", "\"5\"").etag());
            assertEquals(412, api(alice, PUT, IM, "If-Match", "\"2\"").status());

            // Persons only, and only with user:self.
            assertEquals(403, api(client, GET, null).status());
            assertEquals(403, api(client, PUT, MAIL, "If-Match", "\"0\"").status());
            assertEquals(403, api(client, DELETE, null).status());
            assertEquals(403, api(profile, GET, null).status());
            assertEquals(401, api(null, GET, null).status());
            assertEquals(401, api("unknown", PUT, MAIL, "If-Match", "\"0\"").status());
            // A person the realm does not know reads defaults but cannot write.
            assertEquals("\"0\"", api(ghost, GET, null).etag());
            assertEquals(404, api(ghost, PUT, MAIL, "If-Match", "\"0\"").status());
            assertEquals(404, api(ghost, DELETE, null).status());
            // No route reads another person's preferences.
            assertEquals(404, request(GET, "/user/preferences/alice", alice, null).statusCode());
            assertEquals(405, request(POST, ME, alice, MAIL).statusCode());

            // The SDK carries the version in a header and reads it back from the reply.
            var sdk = server.getBean(Users.class);
            var mine = Map.of(IAM_TOKEN, bob);
            var current = sdk.preferences(mine);
            assertEquals("200", current.getHeader(USER_STATUS));
            assertEquals("0", current.getHeader(USER_VERSION));
            var types = Map.of("inbox/message", new TypePreference(List.of(new ChannelChoice("mail", null)), false));
            var saved = sdk.savePreferences(mine, 0, new UserPreferences(types, 0));
            assertEquals("200", saved.getHeader(USER_STATUS));
            assertEquals("1", saved.getHeader(USER_VERSION));
            assertEquals(1, saved.getBody().version());
            assertEquals(types, saved.getBody().types());
            assertEquals("412", sdk.savePreferences(mine, 0, new UserPreferences(types, 0)).getHeader(USER_STATUS));
            assertNull(sdk.savePreferences(mine, 0, new UserPreferences(types, 0)).getBody());
            var cleared = sdk.resetPreferences(mine);
            assertEquals("200", cleared.getHeader(USER_STATUS));
            assertEquals("2", cleared.getHeader(USER_VERSION));
            assertEquals(2, cleared.getBody().version());
            assertEquals(2, sdk.preferences(mine).getBody().version());
            assertEquals("403", sdk.preferences(Map.of(IAM_TOKEN, client)).getHeader(USER_STATUS));

            // Over the bus, a write without the version header is 428; with it, the reply carries the new one.
            var producer = server.getBean(ProducerTemplate.class);
            var missing = producer.request("direct:PRIVILEGED.QUEUE.SERVICE.USER.REQ.V1", input -> {
                var message = input.getMessage();
                message.setHeader(IAM_TOKEN, bob);
                message.setHeader(CORRELATION_ID, "trace");
                message.setHeader(USER_OPERATION, "savePreferences");
                message.setBody(MAIL);
            });
            assertEquals("428", missing.getMessage().getHeader(USER_STATUS));
            assertNull(missing.getMessage().getHeader(USER_VERSION));
            for (String version : List.of("0", "1", "abc", "\"2\"", "2 ")) {
                var stale = producer.request("direct:PRIVILEGED.QUEUE.SERVICE.USER.REQ.V1", input -> {
                    var message = input.getMessage();
                    message.setHeader(IAM_TOKEN, bob);
                    message.setHeader(CORRELATION_ID, "trace");
                    message.setHeader(USER_OPERATION, "savePreferences");
                    message.setHeader(USER_VERSION, version);
                    message.setBody(MAIL);
                });
                assertEquals("412", stale.getMessage().getHeader(USER_STATUS), version);
            }
            var bus = producer.request("direct:PRIVILEGED.QUEUE.SERVICE.USER.REQ.V1", input -> {
                var message = input.getMessage();
                message.setHeader(IAM_TOKEN, bob);
                message.setHeader(CORRELATION_ID, "trace");
                message.setHeader(USER_OPERATION, "savePreferences");
                message.setHeader(USER_VERSION, "2");
                message.setBody(MAIL);
            });
            assertEquals("200", bus.getMessage().getHeader(USER_STATUS));
            assertEquals("3", bus.getMessage().getHeader(USER_VERSION));
            // A bus reset replies with the new version in the same header.
            var busReset = producer.request("direct:PRIVILEGED.QUEUE.SERVICE.USER.REQ.V1", input -> {
                var message = input.getMessage();
                message.setHeader(IAM_TOKEN, bob);
                message.setHeader(CORRELATION_ID, "trace");
                message.setHeader(USER_OPERATION, "resetPreferences");
                message.setBody("{}");
            });
            assertEquals("200", busReset.getMessage().getHeader(USER_STATUS));
            assertEquals("4", busReset.getMessage().getHeader(USER_VERSION));

            // The same through the peer exchange, which relays the version header both ways.
            var peer = request(POST, PEER, null, IM, CLUSTER_PASSPHRASE, KEY, USER_OPERATION, "savePreferences",
                    IAM_TOKEN, bob, USER_VERSION, "4");
            assertEquals("200", peer.headers().firstValue(USER_STATUS).orElseThrow());
            assertEquals("5", peer.headers().firstValue(USER_VERSION).orElseThrow());
            var peerMissing = request(POST, PEER, null, IM, CLUSTER_PASSPHRASE, KEY, USER_OPERATION,
                    "savePreferences", IAM_TOKEN, bob);
            assertEquals("428", peerMissing.headers().firstValue(USER_STATUS).orElseThrow());
            var peerRead = request(POST, PEER, null, "{}", CLUSTER_PASSPHRASE, KEY, USER_OPERATION, "preferences",
                    IAM_TOKEN, bob);
            assertEquals("5", peerRead.headers().firstValue(USER_VERSION).orElseThrow());
            // Operations take no extra fields.
            var extra = request(POST, PEER, null, "{\"subject\":\"alice\"}", CLUSTER_PASSPHRASE, KEY, USER_OPERATION,
                    "preferences", IAM_TOKEN, bob);
            assertEquals("400", extra.headers().firstValue(USER_STATUS).orElseThrow());

            assertFalse(output.getAll().contains("SECRET"));
        }
    }
}
