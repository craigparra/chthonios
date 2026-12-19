package org.chthonios.user.link.gitlab;

import com.github.tomakehurst.wiremock.WireMockServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.apache.camel.impl.DefaultCamelContext;
import org.chthonios.core.model.HttpRequestContext;
import org.chthonios.core.conf.jackson.JacksonConf;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.sdk.HttpAdapters;
import org.chthonios.core.sdk.HttpAddresses;
import org.chthonios.http.bus.HttpAdapterRoutes;
import org.chthonios.http.bus.HttpMetrics;
import org.chthonios.http.conf.AdapterCatalog;
import org.chthonios.user.spi.SourceConfiguration;
import org.chthonios.user.spi.link.LinkMethod;
import org.chthonios.user.spi.link.LinkProvider;
import org.chthonios.user.spi.link.LinkProviderFactory;
import org.chthonios.user.spi.link.LinkUnavailableException;
import org.chthonios.user.spi.link.OAuthConnect;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.net.URI;
import java.net.URLDecoder;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(OutputCaptureExtension.class)
class GitLabLinkProviderTest {
    private static final JsonMapper JSON = JsonMapper.shared();
    private static final Instant NOW = Instant.parse("2026-12-18T00:00:00Z");
    private static final String ISSUER = "https://gitlab.example.org";
    private static final String CLIENT = "chthonios-client";
    private static final String ADMIN_TOKEN = "synthetic-admin-token";
    private static final String BASIC = "Basic " + Base64.getEncoder().encodeToString(
            (CLIENT + ":synthetic-client-secret").getBytes(UTF_8));
    private static final URI REDIRECT = URI.create("https://chthonios.example.org/user/connect/gitlab/callback?x=a%20b&y=1");

    private final WireMockServer gitlab = new WireMockServer(options().bindAddress("127.0.0.1").dynamicPort());
    private final DefaultCamelContext camel = new DefaultCamelContext();
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private HttpAdapters adapters;
    private LinkProvider provider;
    private OAuthConnect connect;
    private final String verifier = "verifier-marker-0123456789012345678901234567890123";
    private final String nonce = "nonce-marker";

    @EnableAutoConfiguration
    static class Plugins {}

    @BeforeEach void start() throws Exception {
        gitlab.start();
        String prefix = "chthonios.adapter.http.adapters.";
        var env = new MockEnvironment()
                .withProperty(prefix + "gitlab-api.base-url", gitlab.baseUrl())
                .withProperty(prefix + "gitlab-api.base-path", "/api/v4")
                .withProperty(prefix + "gitlab-api.headers.PRIVATE-TOKEN", ADMIN_TOKEN)
                .withProperty(prefix + "gitlab-api.connect-timeout", "3s")
                .withProperty(prefix + "gitlab-api.response-timeout", "3s")
                .withProperty(prefix + "gitlab-oauth.base-url", gitlab.baseUrl())
                .withProperty(prefix + "gitlab-oauth.headers.Authorization", BASIC)
                .withProperty(prefix + "gitlab-oauth.connect-timeout", "3s")
                .withProperty(prefix + "gitlab-oauth.response-timeout", "3s");
        env.setActiveProfiles("standalone");
        var addresses = new HttpAddresses(env);
        camel.addRoutes(new HttpAdapterRoutes(new AdapterCatalog(env, addresses), new HttpMetrics(registry)));
        camel.start();
        adapters = new HttpAdapters(addresses);
        adapters.setObjectMapper(new JacksonConf().objectMapper());
        adapters.setProducer(camel.createProducerTemplate());
        warmUp(adapters, "gitlab-api", gitlab);
        var factory = new GitLabLinkFactory(adapters, Clock.fixed(NOW, ZoneOffset.UTC), env);
        provider = factory.create(new SourceConfiguration("gitlab", settings()));
        connect = provider.oauth().orElseThrow();
    }

    private static boolean warm;

    /** A JVM's first HTTP call loads classes for seconds on a slow machine: spend them before a test's timeout runs. */
    private static void warmUp(HttpAdapters adapters, String name, WireMockServer server) {
        for (int i = 0; !warm && i < 5; i++) {
            try {
                warm = adapters.request(name, new HttpRequestContext(Map.of(), null, "GET", "/warm-up", null), "warm-up")
                        .getBody().status() != null;
            } catch (Exception stillCold) {
                // Only the loading matters; try again.
            }
        }
        ThreadLocalState.clear();
        server.resetRequests();
    }

    @AfterEach void stop() throws Exception {
        try {
            ThreadLocalState.clear();
            camel.close();
            registry.close();
        } finally {
            gitlab.stop();
        }
    }

    private static Map<String, String> settings() {
        return Map.of("adapter", "gitlab-api", "oauth-adapter", "gitlab-oauth", "client-id", CLIENT,
                "authorize-url", ISSUER + "/oauth/authorize", "issuer", ISSUER);
    }

    @Test void summaryAndConnect(CapturedOutput output) throws Exception {
        assertEquals("gitlab", provider.name());
        assertEquals(Set.of(LinkMethod.ADMIN, LinkMethod.OAUTH), provider.methods());
        assertEquals(List.of(), provider.match(null));

        // Summary: only the four display fields, never the email or anything else GitLab returns.
        gitlab.stubFor(get("/api/v4/users/101").withHeader("PRIVATE-TOKEN", equalTo(ADMIN_TOKEN))
                .willReturn(okJson("""
                        {"id":101,"username":"alice.gl","name":"Alice","web_url":"https://gitlab.example.org/alice.gl",
                         "state":"active","email":"alice@example.org","is_admin":true}""")));
        var summary = provider.summary("101");
        assertEquals("alice.gl", provider.summary("101").get("username").stringValue());
        assertEquals(JSON.readTree("""
                {"username":"alice.gl","name":"Alice","webUrl":"https://gitlab.example.org/alice.gl",
                 "state":"active"}"""), summary);

        // An unknown account and a hung GitLab both leave the section failed.
        gitlab.stubFor(get("/api/v4/users/102").willReturn(notFound()));
        var unknown = assertThrows(LinkUnavailableException.class, () -> provider.summary("102"));
        gitlab.stubFor(get("/api/v4/users/103").willReturn(okJson("{}").withFixedDelay(6000)));
        long started = System.nanoTime();
        var timeout = assertThrows(LinkUnavailableException.class, () -> provider.summary("103"));
        assertTrue(System.nanoTime() - started < 5_500_000_000L, "the adapter's response timeout bounds the call");
        assertNotEquals(unknown.getMessage(), timeout.getMessage());
        gitlab.stubFor(get("/api/v4/users/104").willReturn(serverError()));
        assertThrows(LinkUnavailableException.class, () -> provider.summary("104"));
        int calls = gitlab.getAllServeEvents().size();
        for (String id : Arrays.asList(null, "", "../users/101", "101?x=1", "abc")) {
            assertThrows(LinkUnavailableException.class, () -> provider.summary(id));
        }
        assertEquals(calls, gitlab.getAllServeEvents().size());

        // Authorization: scope, PKCE S256, nonce and state, all encoded.
        var authorizeUri = connect.authorize("state-marker", nonce, "challenge-marker", REDIRECT);
        assertTrue(authorizeUri.getQuery().contains("code_challenge_method=S256"));
        assertEquals(ISSUER + "/oauth/authorize", authorizeUri.getScheme() + "://" + authorizeUri.getAuthority()
                + authorizeUri.getPath());
        assertEquals(Map.of("response_type", "code", "client_id", CLIENT, "redirect_uri", REDIRECT.toString(),
                "scope", "openid read_user", "state", "state-marker", "nonce", nonce,
                "code_challenge", "challenge-marker", "code_challenge_method", "S256"), query(authorizeUri));
        assertFalse(authorizeUri.getRawQuery().contains(" "));

        // Exchange: client_secret_basic from the adapter, PKCE verifier, and the id_token's sub.
        tokenReturns(claims -> {});
        assertEquals("101", connect.exchange("code-marker", verifier, nonce, REDIRECT));
        var exchange = gitlab.getAllServeEvents().getFirst().getRequest();
        assertEquals("/oauth/token", exchange.getUrl());
        assertEquals(BASIC, exchange.getHeader("Authorization"));
        assertTrue(exchange.getHeader("Content-Type").startsWith("application/x-www-form-urlencoded"));
        assertEquals(Map.of("grant_type", "authorization_code", "code", "code-marker",
                "redirect_uri", REDIRECT.toString(), "code_verifier", verifier), form(exchange.getBodyAsString()));

        // A token within the clock skew still verifies; an expired one does not.
        tokenReturns(claims -> claims.put("exp", NOW.getEpochSecond() - 30));
        assertEquals("101", connect.exchange("code", verifier, nonce, REDIRECT));
        assertThrows(IllegalArgumentException.class, () -> connect.exchange("code", verifier, "other", REDIRECT));

        List<Consumer<ObjectNode>> invalid = List.of(
                claims -> claims.put("aud", "someone-else"),
                claims -> claims.putArray("aud").add("someone-else"),
                claims -> {
                    claims.putArray("aud").add(CLIENT).add("someone-else");
                    claims.put("azp", "someone-else");
                },
                claims -> claims.put("iss", "https://evil.example.org"),
                claims -> claims.remove("iss"),
                claims -> claims.put("nonce", "other"),
                claims -> claims.remove("nonce"),
                claims -> claims.put("exp", NOW.getEpochSecond() - 120),
                claims -> claims.remove("exp"),
                claims -> claims.put("exp", "later"),
                claims -> claims.remove("sub"),
                claims -> claims.put("sub", "../101"));
        for (int i = 0; i < invalid.size(); i++) {
            tokenReturns(invalid.get(i));
            var refused = assertThrows(IllegalArgumentException.class,
                    () -> connect.exchange("code", verifier, nonce, REDIRECT), "case " + i);
            assertFalse(refused.getMessage().contains("101"));
            assertNull(refused.getCause());
        }
        // Several audiences with this client as the authorized party verify.
        tokenReturns(claims -> {
            claims.putArray("aud").add("someone-else").add(CLIENT);
            claims.put("azp", CLIENT);
        });
        assertEquals("101", connect.exchange("code", verifier, nonce, REDIRECT));
        for (String token : List.of("not-a-jwt", "a.b", "a.!!!.c", "a." + b64("[1]") + ".c")) {
            gitlab.stubFor(post("/oauth/token").willReturn(okJson(JSON.createObjectNode()
                    .put("access_token", "access-marker").put("id_token", token).toString())));
            assertThrows(IllegalArgumentException.class, () -> connect.exchange("code", verifier, nonce, REDIRECT));
        }

        // A refused code is a refusal; an outage or an unusable answer is unavailability.
        gitlab.stubFor(post("/oauth/token").willReturn(jsonResponse("{\"error\":\"invalid_grant\"}", 400)));
        assertThrows(IllegalArgumentException.class, () -> connect.exchange("code", verifier, nonce, REDIRECT));
        gitlab.stubFor(post("/oauth/token").willReturn(serverError()));
        assertThrows(LinkUnavailableException.class, () -> connect.exchange("code", verifier, nonce, REDIRECT));
        gitlab.stubFor(post("/oauth/token").willReturn(okJson("{\"access_token\":\"access-marker\"}")));
        assertThrows(LinkUnavailableException.class, () -> connect.exchange("code", verifier, nonce, REDIRECT));
        gitlab.stubFor(post("/oauth/token").willReturn(jsonResponse("{\"error\":\"invalid_client\"}", 401)));
        assertThrows(LinkUnavailableException.class, () -> connect.exchange("code", verifier, nonce, REDIRECT));
        gitlab.stubFor(post("/oauth/token").willReturn(okJson("{}").withFixedDelay(6000)));
        started = System.nanoTime();
        assertThrows(LinkUnavailableException.class, () -> connect.exchange("code", verifier, nonce, REDIRECT));
        assertTrue(System.nanoTime() - started < 5_500_000_000L, "the adapter's response timeout bounds the call");
        for (String blank : Arrays.asList(null, " ")) {
            assertThrows(IllegalArgumentException.class, () -> connect.exchange(blank, verifier, nonce, REDIRECT));
            assertThrows(IllegalArgumentException.class, () -> connect.exchange("code", blank, nonce, REDIRECT));
            assertThrows(IllegalArgumentException.class, () -> connect.exchange("code", verifier, blank, REDIRECT));
        }

        for (String marker : List.of(ADMIN_TOKEN, "synthetic-client-secret", "alice", "code-marker", verifier,
                "access-marker", "state-marker", nonce, "challenge-marker", "eyJ")) {
            assertFalse(output.getAll().contains(marker), "logged a private value");
        }
    }

    @Test void validatesSettingsWhenCreated() {
        var factory = new GitLabLinkFactory(adapters, Clock.systemUTC(), new MockEnvironment());
        assertEquals("gitlab", factory.type());
        for (String key : settings().keySet()) {
            for (String value : Arrays.asList(null, " ")) {
                var partial = new HashMap<>(settings());
                if (value == null) partial.remove(key); else partial.put(key, value);
                var failure = assertThrows(IllegalArgumentException.class,
                        () -> factory.create(new SourceConfiguration("gitlab", partial)));
                assertTrue(failure.getMessage().contains("'" + key + "'"), failure.getMessage());
            }
        }
        for (var bad : List.of(Map.of("authorize-url", "not a url"), Map.of("authorize-url", "ftp://gitlab.example.org"),
                Map.of("authorize-url", "http://gitlab.example.org/oauth/authorize"),
                Map.of("authorize-url", "http://127.0.0.2.example.org/oauth/authorize"),
                Map.of("authorize-url", ISSUER + "/oauth/authorize?x=1"), Map.of("adapter", "Not A Name"),
                Map.of("oauth-adapter", "http://gitlab.example.org"), Map.of("token", "private"))) {
            var changed = new HashMap<>(settings());
            changed.putAll(bad);
            assertThrows(IllegalArgumentException.class, () -> factory.create(new SourceConfiguration("gitlab", changed)));
        }
        assertEquals("work", factory.create(new SourceConfiguration("work", settings())).name());
        var plain = new HashMap<>(settings());
        plain.put("authorize-url", "http://gitlab.example.org/oauth/authorize");
        assertEquals("Invalid GitLab link setting 'authorize-url'", assertThrows(IllegalArgumentException.class,
                () -> factory.create(new SourceConfiguration("work", plain))).getMessage());
        for (String loopback : List.of("http://127.0.0.1:8929", "http://localhost:8929", "http://[::1]:8929",
                "https://gitlab.example.org")) {
            var local = new HashMap<>(settings());
            local.put("authorize-url", loopback + "/oauth/authorize");
            var authorize = factory.create(new SourceConfiguration("work", local)).oauth().orElseThrow()
                    .authorize("state", "nonce", "challenge", REDIRECT);
            assertTrue(authorize.toString().startsWith(loopback + "/oauth/authorize?"));
        }
    }

    @Test void externalIdsAreGitLabUserIds() {
        for (String id : List.of("1", "101", "9".repeat(20))) assertEquals(id, provider.canonical(id));
        for (String refused : Arrays.asList(null, "", "0", "0101", " 101", "101 ", "+101", "1e3", "x101",
                "1".repeat(21), "\u0661\u0660\u0661")) {
            var failure = assertThrows(IllegalArgumentException.class, () -> provider.canonical(refused));
            assertFalse(refused != null && !refused.isBlank() && failure.getMessage().contains(refused.strip()),
                    "quoted the ID");
        }
        // A token naming a non-canonical ID proves nothing.
        tokenReturns(claims -> claims.put("sub", "0101"));
        assertThrows(IllegalArgumentException.class, () -> connect.exchange("code", verifier, nonce, REDIRECT));
    }

    /**
     * The ID token's signature is not checked, so its adapters must be HTTPS. When bus-http runs in this process its
     * adapters' origins are in the environment, and a plain-HTTP origin off loopback refuses startup.
     */
    @Test void adaptersInThisProcessMustBeHttps() {
        String prefix = "chthonios.adapter.http.adapters.";
        for (String setting : List.of("adapter", "oauth-adapter")) {
            String adapter = settings().get(setting);
            for (String origin : List.of("http://gitlab.example.org", "http://127.0.0.2.example.org:80",
                    "ftp://gitlab.example.org", "not a url", "//gitlab.example.org")) {
                var env = new MockEnvironment().withProperty(prefix + "gitlab-api.base-url", "https://gitlab.example.org")
                        .withProperty(prefix + "gitlab-oauth.base-url", "https://gitlab.example.org")
                        .withProperty(prefix + adapter + ".base-url", origin);
                var failure = assertThrows(IllegalArgumentException.class, () -> new GitLabLinkFactory(adapters,
                        Clock.systemUTC(), env).create(new SourceConfiguration("work", settings())));
                assertTrue(failure.getMessage().contains("'" + prefix + adapter + ".base-url'"), failure.getMessage());
                assertFalse(failure.getMessage().contains(origin), "quoted the origin");
            }
        }
        for (String origin : List.of("https://gitlab.example.org", "HTTPS://gitlab.example.org/x", "http://127.0.0.1:8929",
                "http://localhost:8929", "http://[::1]:8929")) {
            var env = new MockEnvironment().withProperty(prefix + "gitlab-api.base-url", origin)
                    .withProperty(prefix + "gitlab-oauth.base-url", origin);
            assertEquals("work", new GitLabLinkFactory(adapters, Clock.systemUTC(), env)
                    .create(new SourceConfiguration("work", settings())).name());
        }
        // With bus-http in another service the origins are not visible here, and the deployment must declare HTTPS.
        assertEquals("work", new GitLabLinkFactory(adapters, Clock.systemUTC(), new MockEnvironment())
                .create(new SourceConfiguration("work", settings())).name());
    }

    @Test void autoConfigurationSuppliesTheFactory() {
        new ApplicationContextRunner().withUserConfiguration(Plugins.class)
                .withInitializer(app -> app.getBeanFactory().registerSingleton("httpAdapters",
                        new HttpAdapters(new HttpAddresses(new MockEnvironment()))))
                .run(app -> assertEquals("gitlab", app.getBean(LinkProviderFactory.class).type()));
    }

    private void tokenReturns(Consumer<ObjectNode> mutation) {
        var claims = JSON.createObjectNode().put("iss", ISSUER).put("sub", "101").put("aud", CLIENT)
                .put("exp", NOW.getEpochSecond() + 120).put("iat", NOW.getEpochSecond()).put("nonce", nonce)
                .put("email", "alice@example.org");
        mutation.accept(claims);
        String token = b64("{\"alg\":\"RS256\",\"kid\":\"k1\"}") + "." + b64(claims.toString()) + ".c2lnbmF0dXJl";
        gitlab.resetRequests();
        gitlab.stubFor(post("/oauth/token").willReturn(okJson(JSON.createObjectNode().put("access_token", "access-marker")
                .put("token_type", "Bearer").put("id_token", token).toString())));
    }

    private static String b64(String json) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(UTF_8));
    }

    private static Map<String, String> query(URI uri) {
        return form(uri.getRawQuery());
    }

    private static Map<String, String> form(String encoded) {
        return Arrays.stream(encoded.split("&")).map(pair -> pair.split("=", 2)).collect(Collectors.toMap(
                pair -> URLDecoder.decode(pair[0], UTF_8), pair -> URLDecoder.decode(pair[1], UTF_8)));
    }
}
