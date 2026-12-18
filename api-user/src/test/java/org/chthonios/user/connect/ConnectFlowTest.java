package org.chthonios.user.connect;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.chthonios.core.sdk.Iam;
import org.chthonios.user.Application;
import org.chthonios.user.directory.DirectorySnapshot;
import org.chthonios.user.directory.SnapshotCache;
import org.chthonios.user.directory.SnapshotStore;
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
import org.chthonios.user.spi.link.OAuthConnect;
import org.chthonios.user.store.LinkRecord;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.TestSocketUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;

import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

@Isolated
@ExtendWith(OutputCaptureExtension.class)
class ConnectFlowTest {
    private static final JsonMapper JSON = JsonMapper.shared();
    private static final String AUDIENCE = "https://service-user-v1.dev.chthonios.org";
    private static final String GITLAB = "https://gitlab.test/oauth/authorize";
    private static final SecureRandom RANDOM = new SecureRandom();
    /** Every secret the flow handles, so the log can be searched for them afterwards. */
    private static final List<String> SECRETS = new ArrayList<>();
    private static final Map<String, String> ANCHORS = new ConcurrentHashMap<>();
    private static RSAKey key;

    @TempDir Path home;
    private final int port = TestSocketUtils.findAvailableTcpPort();
    private final String origin = "http://127.0.0.1:" + port;
    private final String issuer = origin + "/iam/realms/default";

    private static String opaque() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String value = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        SECRETS.add(value);
        return value;
    }

    private static String sha256(String value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(UTF_8)));
    }

    /** IAM's browser sign-in, played by the test: a sign-in code names the person who signed in. */
    static final class FakeIam extends Iam {
        final Map<String, String[]> started = new ConcurrentHashMap<>();
        final Map<String, String> codes = new ConcurrentHashMap<>();
        final Map<String, String> handles = new ConcurrentHashMap<>();
        volatile String issuer;
        /** When set, the next completed sign-in names this path instead of the one it started with. */
        volatile String tamperedPath;
        /** When set, IAM cannot be reached. */
        volatile boolean down;

        @Override public Reply call(String realm, String op, String auth, Map<String, ?> parameters) throws Exception {
            if (down) throw new java.io.IOException("IAM is down");
            if (op.equals("jwks")) return new Reply(200, JSON.readTree(new JWKSet(key.toPublicJWK()).toString()));
            if (!realm.equals("default") || !Iam.basic("reader", "secret").equals(auth)) {
                return new Reply(401, JSON.createObjectNode().put("error", "invalid_client"));
            }
            switch (op) {
                case "browser.start" -> {
                    assertEquals("user", parameters.get("app"));
                    String state = opaque();
                    SECRETS.add((String) parameters.get("binding"));
                    started.put(state,
                            new String[]{(String) parameters.get("binding"), (String) parameters.get("path")});
                    return new Reply(200, JSON.createObjectNode().put("state", state).put("issuer", issuer)
                            .put("authorization_url", issuer + "/oauth2/authorize?state=" + state));
                }
                case "browser.complete" -> {
                    var start = started.remove((String) parameters.get("state"));
                    String subject = codes.remove((String) parameters.get("code"));
                    if (start == null || subject == null || !start[0].equals(parameters.get("binding"))) {
                        return new Reply(400, JSON.createObjectNode().put("error", "invalid_grant"));
                    }
                    String handle = opaque();
                    handles.put(handle, subject);
                    String path = tamperedPath != null ? tamperedPath : start[1];
                    tamperedPath = null;
                    return new Reply(200, JSON.createObjectNode().put("handle", handle).put("issuer", issuer)
                            .put("path", path).put("expires_at", 0));
                }
                case "browser.resolve" -> {
                    String subject = handles.get((String) parameters.get("handle"));
                    if (subject == null) return new Reply(401, JSON.createObjectNode().put("error", "invalid_token"));
                    var claims = new JWTClaimsSet.Builder().issuer(issuer).subject(subject).audience(AUDIENCE)
                            .claim("scope", "user:self").expirationTime(Date.from(Instant.now().plusSeconds(300)))
                            .build();
                    var token = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("one").build(), claims);
                    token.sign(new RSASSASigner(key));
                    String serialized = token.serialize();
                    SECRETS.add(serialized);
                    return new Reply(200, JSON.createObjectNode().put("access_token", serialized));
                }
                default -> {
                    return new Reply(400, JSON.createObjectNode().put("error", "invalid_request"));
                }
            }
        }
    }

    /** GitLab's authorization server, played by the test. A grant's code proves one external ID. */
    static final class FakeOAuth implements OAuthConnect {
        record Authorized(String nonce, String challenge, URI redirect) {}

        record Grant(String state, String externalId) {}

        final Map<String, Authorized> authorized = new ConcurrentHashMap<>();
        final Map<String, Grant> grants = new ConcurrentHashMap<>();
        final List<URI> redeemedAt = java.util.Collections.synchronizedList(new ArrayList<>());

        @Override public URI authorize(String state, String nonce, String challenge, URI redirect) {
            authorized.put(state, new Authorized(nonce, challenge, redirect));
            return URI.create(GITLAB + "?state=" + state);
        }

        @Override public String exchange(String code, String verifier, String nonce, URI redirect)
                throws LinkUnavailableException {
            SECRETS.add(verifier);
            var grant = grants.remove(code);
            if (grant == null) throw new IllegalArgumentException("Unknown code");
            var request = authorized.get(grant.state());
            try {
                String proof = Base64.getUrlEncoder().withoutPadding().encodeToString(
                        MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
                // The redirect is recorded, not checked, so that only the gateway's own checks refuse another
                // instance's callback.
                redeemedAt.add(redirect);
                if (!request.challenge().equals(proof) || !request.nonce().equals(nonce)) {
                    throw new IllegalArgumentException("Proof mismatch");
                }
            } catch (java.security.NoSuchAlgorithmException impossible) {
                throw new IllegalStateException(impossible);
            }
            return switch (grant.externalId()) {
                case "down" -> throw new LinkUnavailableException("GitLab could not be reached");
                case "refused" -> throw new IllegalArgumentException("Refused");
                default -> grant.externalId();
            };
        }

        String grant(String state, String externalId) {
            String code = opaque();
            grants.put(code, new Grant(state, externalId));
            return code;
        }
    }

    static final FakeOAuth OAUTH = new FakeOAuth();
    static final FakeIam IAM = new FakeIam();

    static class Fixtures {
        @Bean @Primary Iam localIam() {
            return IAM;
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
                            return new DirectoryScan(ANCHORS.entrySet().stream().map(entry -> new SourcePrincipal(
                                    entry.getKey(), entry.getValue(), PrincipalKind.PERSON, entry.getKey(), null, null,
                                    null, null, null, null, null, null, null)).toList(), List.of());
                        }
                    };
                }
            };
        }

        @Bean LinkProviderFactory fakeLinks() {
            return new LinkProviderFactory() {
                @Override public String type() { return "fake"; }
                @Override public LinkProvider create(SourceConfiguration config) {
                    return new LinkProvider() {
                        @Override public String name() { return config.name(); }
                        @Override public Set<LinkMethod> methods() {
                            return Set.of(LinkMethod.ADMIN, LinkMethod.OAUTH);
                        }
                        @Override public JsonNode summary(String externalId) {
                            return JsonNodeFactory.instance.objectNode().put("name", "Linked");
                        }
                        @Override public Optional<OAuthConnect> oauth() { return Optional.of(OAUTH); }
                    };
                }
            };
        }
    }

    /** One browser: its own cookies, no redirects followed. */
    final class Browser {
        final Map<String, String> cookies = new LinkedHashMap<>();
        final List<String> set = new ArrayList<>();

        Page get(String target) throws Exception {
            var request = HttpRequest.newBuilder(URI.create(target.startsWith("http") ? target : origin + target))
                    .header("Accept", "text/html");
            if (!cookies.isEmpty()) {
                request.header("Cookie", String.join("; ", cookies.entrySet().stream()
                        .map(cookie -> cookie.getKey() + "=" + cookie.getValue()).toList()));
            }
            try (var client = HttpClient.newHttpClient()) {
                var response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
                for (String header : response.headers().allValues("Set-Cookie")) {
                    set.add(header);
                    String pair = header.split(";", 2)[0];
                    String name = pair.substring(0, pair.indexOf('='));
                    String value = pair.substring(pair.indexOf('=') + 1);
                    if (value.isEmpty() || header.contains("Max-Age=0")) cookies.remove(name);
                    else cookies.put(name, value);
                }
                return new Page(response.statusCode(), response.headers().firstValue("Location").orElse(null),
                        response.body(), response.headers().firstValue("Referrer-Policy").orElse(null));
            }
        }

        /** Starts a GitLab connect, signing in to IAM as {@code subject} first if needed; returns the OAuth state. */
        String connect(String subject, String instance) throws Exception {
            var page = get("/user/connect/default/" + instance);
            assertEquals(303, page.status());
            if (page.location().startsWith(issuer + "/oauth2/authorize?")) {
                String signIn = query(page.location()).get("state");
                String code = opaque();
                IAM.codes.put(code, subject);
                var back = get("/user/login/callback?state=" + signIn + "&iss=" + URLEncoder.encode(issuer, UTF_8)
                        + "&code=" + code);
                assertEquals(303, back.status());
                assertEquals("/user/connect/default/" + instance, back.location());
                page = get(back.location());
                assertEquals(303, page.status());
            }
            assertTrue(page.location().startsWith(GITLAB + "?"), page.location());
            String state = query(page.location()).get("state");
            SECRETS.add(state);
            SECRETS.add(OAUTH.authorized.get(state).nonce());
            SECRETS.add(OAUTH.authorized.get(state).challenge());
            return state;
        }

        Page callback(String instance, String state, String code) throws Exception {
            return get("/user/connect/default/" + instance + "/callback?state=" + state + "&code=" + code);
        }
    }

    record Page(int status, String location, String body, String referrer) {}

    private static Map<String, String> query(String url) {
        var values = new HashMap<String, String>();
        for (String pair : URI.create(url).getRawQuery().split("&")) {
            String[] parts = pair.split("=", 2);
            values.put(parts[0], URLDecoder.decode(parts[1], UTF_8));
        }
        return values;
    }

    private ConfigurableApplicationContext start() throws Exception {
        key = new RSAKeyGenerator(2048).keyID("one").algorithm(JWSAlgorithm.RS256).generate();
        IAM.issuer = issuer;
        ANCHORS.put("alice", "a-1");
        ANCHORS.put("bob", "b-1");
        String prefix = "chthonios.service.user.";
        return new SpringApplicationBuilder(Application.class, Fixtures.class).run(
                "--spring.config.location=optional:classpath:/", "--spring.profiles.active=http",
                "--spring.main.banner-mode=off", "--server.address=127.0.0.1", "--server.port=" + port,
                "--management.server.address=127.0.0.1", "--management.server.port=0",
                "--spring.artemis.embedded.data-directory=" + home, "--chthonios.home=" + home,
                "--chthonios.service.replyto.suffix=node.1", "--chthonios.cluster.passphrase=peer-key",
                "--chthonios.service.http.url=" + origin, "--chthonios.service.iam.base-url=" + origin + "/iam",
                "--" + prefix + "base-url=" + origin + "/user",
                "--" + prefix + "client.id=reader", "--" + prefix + "client.secret=secret",
                "--" + prefix + "cache.secret=synthetic-secret", "--" + prefix + "cache.salt=synthetic-salt",
                "--" + prefix + "cache.iterations=1000",
                "--" + prefix + "directory.corp.type=fake", "--" + prefix + "realms.default.directory=corp",
                "--" + prefix + "links.gitlab.type=fake", "--" + prefix + "links.jira.type=fake",
                "--" + prefix + "realms.default.links=gitlab,jira");
    }

    private static LinkRecord only(List<LinkRecord> links) {
        assertEquals(1, links.size());
        return links.getFirst();
    }

    @Test void connectIsBoundToOneBrowserAndPerson(CapturedOutput output) throws Exception {
        try (var server = start()) {
            var store = server.getBean(LinkStore.class);
            var jdbc = server.getBean("userJdbcTemplate", JdbcTemplate.class);
            var snapshots = server.getBean(SnapshotStore.class);
            java.util.function.Function<String, List<LinkRecord>> links = subject -> store.find("default", subject);
            var pages = new ArrayList<Page>();

            // Without a user-gateway session, the browser goes to IAM's sign-in first, and gets no binding cookie.
            var stranger = new Browser();
            var anonymous = stranger.get("/user/connect/default/gitlab");
            assertEquals(303, anonymous.status());
            assertTrue(anonymous.location().startsWith(issuer + "/oauth2/authorize?"));
            assertFalse(stranger.cookies.containsKey("__Host-connect-binding"));
            String loginCookie = stranger.set.getFirst();
            assertTrue(loginCookie.startsWith("__Host-user-user-"), loginCookie);
            for (String attribute : List.of("Path=/;", "Secure", "HttpOnly", "SameSite=Lax")) {
                assertTrue((loginCookie + ";").contains(attribute), attribute + " in " + loginCookie);
            }
            // IAM's return without the login cookie it was started with is refused.
            String signInState = query(anonymous.location()).get("state");
            String strangerCode = opaque();
            IAM.codes.put(strangerCode, "alice");
            assertEquals(400, new Browser().get("/user/login/callback?state=" + signInState + "&iss="
                    + URLEncoder.encode(issuer, UTF_8) + "&code=" + strangerCode).status());
            // A sign-in whose reply names another destination opens no session.
            var tampered = new Browser();
            var toIam = tampered.get("/user/connect/default/gitlab");
            String tamperedCode = opaque();
            IAM.codes.put(tamperedCode, "alice");
            IAM.tamperedPath = "/user/connect/default/gitlab?next=https://evil.test";
            var refusedReturn = tampered.get("/user/login/callback?state=" + query(toIam.location()).get("state")
                    + "&iss=" + URLEncoder.encode(issuer, UTF_8) + "&code=" + tamperedCode);
            assertEquals(400, refusedReturn.status());
            assertNull(refusedReturn.location());
            assertFalse(tampered.cookies.containsKey("__Host-user-user"));

            // Happy path: alice signs in, is sent to GitLab, and comes back with a code.
            var alice = new Browser();
            String state = alice.connect("alice", "gitlab");
            assertTrue(state.matches("[A-Za-z0-9_-]{43,}"), "state carries at least 128 random bits");
            var authorized = OAUTH.authorized.get(state);
            assertTrue(authorized.nonce().matches("[A-Za-z0-9_-]{43,}"));
            assertEquals(URI.create(origin + "/user/connect/default/gitlab/callback"), authorized.redirect());
            String bindingHeader = alice.set.stream().filter(h -> h.startsWith("__Host-connect-binding="))
                    .findFirst().orElseThrow();
            for (String attribute : List.of("Path=/;", "Secure", "HttpOnly", "SameSite=Lax")) {
                assertTrue((bindingHeader + ";").contains(attribute), attribute + " in " + bindingHeader);
            }
            String bindingName = bindingHeader.substring(0, bindingHeader.indexOf('='));
            String binding = alice.cookies.get(bindingName);
            assertTrue(binding.matches("[A-Za-z0-9_-]{43,}"));
            SECRETS.add(binding);

            // The state row holds digests of the state and the cookie, never the values themselves.
            var row = jdbc.queryForMap("select * from user_connect_states");
            assertEquals(sha256(binding), row.get("binding_digest"));
            assertEquals("alice", row.get("subject"));
            assertEquals("corp:a-1", row.get("anchor"));
            assertEquals("gitlab", row.get("instance"));
            for (Object value : row.values()) {
                assertNotEquals(binding, String.valueOf(value));
                assertNotEquals(state, String.valueOf(value));
            }
            var expires = jdbc.queryForObject("select expires_at from user_connect_states",
                    java.time.OffsetDateTime.class).toInstant();
            assertTrue(Duration.between(Instant.now(), expires).compareTo(Duration.ofMinutes(10)) <= 0);
            assertTrue(Duration.between(Instant.now(), expires).compareTo(Duration.ofMinutes(9)) > 0);

            var linked = alice.callback("gitlab", state, OAUTH.grant(state, "101"));
            pages.add(linked);
            assertEquals(200, linked.status());
            assertEquals("no-referrer", linked.referrer());
            assertEquals("oauth", only(links.apply("alice")).method());
            assertEquals("101", only(links.apply("alice")).externalId());
            assertEquals("corp:a-1", only(links.apply("alice")).anchor());
            assertEquals(List.of(authorized.redirect()), OAUTH.redeemedAt);

            // The callback replayed, even from the same browser still holding its cookie and with a fresh code,
            // stores nothing more.
            assertFalse(alice.cookies.containsKey(bindingName), "the callback clears the binding cookie");
            alice.cookies.put(bindingName, binding);
            var replay = alice.callback("gitlab", state, OAUTH.grant(state, "202"));
            pages.add(replay);
            assertEquals(400, replay.status());
            assertEquals("101", only(links.apply("alice")).externalId());

            // bob starts; a second browser without bob's binding cookie cannot finish, nor can bob afterwards.
            var bob = new Browser();
            String bobs = bob.connect("bob", "gitlab");
            var otherBrowser = new Browser().callback("gitlab", bobs, OAUTH.grant(bobs, "303"));
            pages.add(otherBrowser);
            assertEquals(400, otherBrowser.status());
            // Nor can alice, signed in and holding her own binding cookie, finish bob's flow.
            String alices = alice.connect("alice", "jira");
            var alicesBrowser = alice.callback("gitlab", bobs, OAUTH.grant(bobs, "303"));
            pages.add(alicesBrowser);
            assertEquals(400, alicesBrowser.status());
            assertEquals(400, bob.callback("gitlab", bobs, OAUTH.grant(bobs, "303")).status());
            assertTrue(links.apply("alice").stream().noneMatch(link -> link.instance().equals("jira")));
            assertTrue(alices.matches("[A-Za-z0-9_-]{43,}"));

            // A state issued for gitlab is refused on jira's callback, and is spent by the attempt.
            String forGitlab = bob.connect("bob", "gitlab");
            String bobsBinding = bob.cookies.get(bindingName);
            var wrongInstance = bob.callback("jira", forGitlab, OAUTH.grant(forGitlab, "303"));
            bob.cookies.put(bindingName, bobsBinding);
            pages.add(wrongInstance);
            assertEquals(400, wrongInstance.status());
            assertEquals(400, bob.callback("gitlab", forGitlab, OAUTH.grant(forGitlab, "303")).status());
            assertEquals(0, links.apply("bob").size());

            // A state issued in the default realm is refused on another realm's callback, and is spent by the attempt.
            String forDefault = bob.connect("bob", "gitlab");
            bobsBinding = bob.cookies.get(bindingName);
            var wrongRealm = bob.get("/user/connect/partners/gitlab/callback?state=" + forDefault + "&code="
                    + OAUTH.grant(forDefault, "303"));
            bob.cookies.put(bindingName, bobsBinding);
            pages.add(wrongRealm);
            assertEquals(400, wrongRealm.status());
            assertEquals(400, bob.callback("gitlab", forDefault, OAUTH.grant(forDefault, "303")).status());
            assertEquals(0, links.apply("bob").size());

            // The start takes no query, and the old query form is not a start.
            int cookiesSet = bob.set.size();
            assertEquals(400, bob.get("/user/connect/default/gitlab?realm=default").status());
            assertEquals(404, bob.get("/user/connect/gitlab?realm=default").status());
            assertEquals(cookiesSet, bob.set.size(), "a refused start sets no cookie");

            // An expired state.
            String late = bob.connect("bob", "gitlab");
            jdbc.update("update user_connect_states set expires_at = ?", Timestamp.from(Instant.now().minusSeconds(1)));
            var expired = bob.callback("gitlab", late, OAUTH.grant(late, "303"));
            pages.add(expired);
            assertEquals(400, expired.status());

            // GitLab's error callback spends the state.
            String denied = bob.connect("bob", "gitlab");
            bobsBinding = bob.cookies.get(bindingName);
            var error = bob.get("/user/connect/default/gitlab/callback?state=" + denied + "&error=access_denied");
            bob.cookies.put(bindingName, bobsBinding);
            pages.add(error);
            assertEquals(400, error.status());
            assertEquals(400, bob.callback("gitlab", denied, OAUTH.grant(denied, "303")).status());

            // Refusals and outages at GitLab store nothing.
            String refused = bob.connect("bob", "gitlab");
            assertEquals(400, bob.callback("gitlab", refused, OAUTH.grant(refused, "refused")).status());
            String outage = bob.connect("bob", "gitlab");
            var unavailable = bob.callback("gitlab", outage, OAUTH.grant(outage, "down"));
            pages.add(unavailable);
            assertEquals(503, unavailable.status());

            // An external account someone else holds conflicts.
            String taken = bob.connect("bob", "gitlab");
            var conflict = bob.callback("gitlab", taken, OAUTH.grant(taken, "101"));
            pages.add(conflict);
            assertEquals(409, conflict.status());
            assertEquals(0, links.apply("bob").size());

            // bob's username passes to someone else between start and callback.
            String before = bob.connect("bob", "gitlab");
            ANCHORS.put("bob", "b-2");
            assertTrue(snapshots.refresh("default"));
            var reanchored = bob.callback("gitlab", before, OAUTH.grant(before, "303"));
            pages.add(reanchored);
            assertEquals(409, reanchored.status());
            assertEquals(0, links.apply("bob").size());

            // A shared browser: alice starts, signs out, and bob signs in before the callback. Nothing is linked.
            var shared = new Browser();
            String alicesFlow = shared.connect("alice", "jira");
            IAM.handles.remove(shared.cookies.get("__Host-user-user"));
            shared.cookies.remove("__Host-user-user");
            var signInAgain = shared.get("/user/connect/default/gitlab");
            String bobCode = opaque();
            IAM.codes.put(bobCode, "bob");
            assertEquals(303, shared.get("/user/login/callback?state=" + query(signInAgain.location()).get("state")
                    + "&iss=" + URLEncoder.encode(issuer, UTF_8) + "&code=" + bobCode).status());
            assertTrue(shared.cookies.containsKey("__Host-user-user"));
            assertTrue(shared.cookies.containsKey("__Host-connect-binding"));
            var handedOver = shared.callback("jira", alicesFlow, OAUTH.grant(alicesFlow, "404"));
            pages.add(handedOver);
            assertEquals(400, handedOver.status());
            assertTrue(links.apply("alice").stream().noneMatch(link -> link.instance().equals("jira")));
            assertTrue(links.apply("bob").stream().noneMatch(link -> link.instance().equals("jira")));

            // A callback with the binding cookie but no session is refused, and spends the state.
            String unsigned = bob.connect("bob", "jira");
            String bobsSession = bob.cookies.remove("__Host-user-user");
            var noSession = bob.callback("jira", unsigned, OAUTH.grant(unsigned, "404"));
            pages.add(noSession);
            assertEquals(400, noSession.status());
            bob.cookies.put("__Host-user-user", bobsSession);
            assertTrue(links.apply("bob").stream().noneMatch(link -> link.instance().equals("jira")));

            // The new bob, started afresh, can connect.
            String fresh = bob.connect("bob", "gitlab");
            assertEquals(200, bob.callback("gitlab", fresh, OAUTH.grant(fresh, "303")).status());
            assertEquals("corp:b-2", only(links.apply("bob")).anchor());

            // A cross-site GET to the callback, with a made-up state, an error, or another person's state, does not
            // cancel this browser's pending connect: the binding cookie is cleared only when this browser's flow is.
            String kept = alice.connect("alice", "jira");
            String keptBinding = alice.cookies.get(bindingName);
            String othersState = bob.connect("bob", "jira");
            for (String forged : List.of("/user/connect/default/jira/callback?state=" + opaque() + "&code=" + opaque(),
                    "/user/connect/default/jira/callback?state=" + opaque() + "&error=access_denied",
                    "/user/connect/default/jira/callback?state=" + othersState + "&code="
                            + OAUTH.grant(othersState, "505"))) {
                var refusedForged = alice.get(forged);
                pages.add(refusedForged);
                assertEquals(400, refusedForged.status());
                assertEquals(keptBinding, alice.cookies.get(bindingName), "a forged callback kept the cookie");
            }
            assertEquals(200, alice.callback("jira", kept, OAUTH.grant(kept, "404")).status());
            assertFalse(alice.cookies.containsKey(bindingName));
            assertEquals("404", store.find("default", "alice", "jira").orElseThrow().externalId());

            // IAM outages answer 503 and leave the operator one fixed warning each.
            String during = bob.connect("bob", "jira");
            IAM.down = true;
            try {
                var startDown = bob.get("/user/connect/default/jira");
                pages.add(startDown);
                assertEquals(503, startDown.status());
                var callbackDown = bob.callback("jira", during, OAUTH.grant(during, "505"));
                pages.add(callbackDown);
                assertEquals(503, callbackDown.status());
            } finally {
                IAM.down = false;
            }
            String warned = output.getAll();
            for (String warning : List.of("Connect start unavailable (ServiceUnavailableException)",
                    "Connect callback could not check the session", "Connect callback could not redeem the code")) {
                assertTrue(warned.contains(warning), warning);
            }

            // Pages carry fixed words only.
            for (var page : pages) {
                String text = page.body().replaceAll("<[^>]+>", " ").strip().replaceAll("\\s+", " ");
                assertTrue(Set.of("Linked Linked", "Expired Expired", "Failed Failed").contains(text), text);
                assertFalse(page.body().contains("101"));
            }
            assertEquals("Linked Linked", linked.body().replaceAll("<[^>]+>", " ").strip().replaceAll("\\s+", " "));

            // Take is single use under concurrency: of two simultaneous takes with the right cookie, one wins.
            var states = server.getBean(ConnectStates.class);
            try (var pool = Executors.newFixedThreadPool(2)) {
                for (int round = 0; round < 20; round++) {
                    String cookie = opaque();
                    var issued = states.issue("default", "bob", "corp:b-2", "gitlab", cookie);
                    SECRETS.addAll(List.of(issued.state(), issued.nonce(), issued.verifier()));
                    var go = new CountDownLatch(1);
                    var takes = new ArrayList<Future<Optional<ConnectStates.Pending>>>();
                    for (int i = 0; i < 2; i++) {
                        takes.add(pool.submit(() -> {
                            go.await();
                            return states.take(issued.state(), "default", "gitlab", cookie);
                        }));
                    }
                    go.countDown();
                    int won = 0;
                    for (var take : takes) won += take.get().isPresent() ? 1 : 0;
                    assertEquals(1, won);
                }
            }
            var issued = states.issue("default", "bob", "corp:b-2", "gitlab", "cookie-value");
            assertNotEquals(issued.state(), issued.nonce());
            assertNotEquals(issued.nonce(), issued.verifier());
            var pending = states.take(issued.state(), "default", "gitlab", "cookie-value").orElseThrow();
            assertEquals(List.of("default", "bob", "corp:b-2", "gitlab", issued.nonce(), issued.verifier()),
                    List.of(pending.realm(), pending.subject(), pending.anchor(), pending.instance(), pending.nonce(),
                            pending.verifier()));
            assertFalse(pending.toString().contains(issued.verifier()));

            // Nothing secret reaches the log.
            String log = output.getAll();
            for (String secret : SECRETS) assertFalse(log.contains(secret));
            for (String id : List.of("101", "303")) assertFalse(log.contains("externalId=" + id));
        }
    }
}
