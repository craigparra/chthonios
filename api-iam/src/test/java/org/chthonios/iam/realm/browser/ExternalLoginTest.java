package org.chthonios.iam.realm.browser;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import org.chthonios.iam.realm.oauth.CapturedLog;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.TestSocketUtils;

import java.net.CookieManager;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.regex.Pattern;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAM;
import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.chthonios.iam.realm.oauth.OAuthCalls.IAC;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doReturn;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "chthonios.service.iam.api.path=",
        "spring.ldap.embedded.port=0",
        "chthonios.service.iam.realms.default.grants[0].group=system:authenticated",
        "chthonios.service.iam.realms.default.grants[0].audience=" + IAC,
        "chthonios.service.iam.realms.default.grants[0].scopes=iac:read",
        "chthonios.service.iam.realms.default.sources=",
        "chthonios.service.iam.realms.manual.sources=",
        "chthonios.service.iam.realms.manual.interactive.auto-redirect=false",
        "chthonios.service.iam.realms.default.interactive.clients[0].id=reader",
        "chthonios.service.iam.realms.default.interactive.clients[0].grants=authorization_code",
        "chthonios.service.iam.realms.default.interactive.clients[0].redirect-uris=https://reader.test/login",
        "chthonios.service.iam.realms.default.interactive.clients[0].resources=" + IAC,
        "chthonios.service.iam.realms.default.interactive.clients[0].scopes=iac:read",
        "chthonios.service.iam.realms.default.providers.work.upstream-logout=true",
        "chthonios.service.iam.realms.entra.sources=",
        "chthonios.service.iam.realms.entra.providers.entra.issuer-uri=" + ExternalLoginTest.ENTRA,
        "chthonios.service.iam.realms.entra.providers.entra.client-id=iam",
        "chthonios.service.iam.realms.entra.providers.entra.groups-from=claim",
        "chthonios.service.iam.realms.entra.providers.entra.admission.allowed-groups=staff"
})
@ActiveProfiles(PROFILE_IN_MEMORY)
@DirtiesContext
class ExternalLoginTest {
    private static final String ROOT = "/realms/default";
    static final String TENANT = "11111111-2222-4333-8444-555555555555";
    static final String ENTRA = "https://login.microsoftonline.com/" + TENANT + "/v2.0";
    private static HttpServer server;
    private static String issuer;
    private static volatile String request;
    private static volatile boolean malformed;
    private static volatile boolean outage;
    private final CookieManager cookies = new CookieManager();
    private final HttpClient browser = HttpClient.newBuilder().cookieHandler(cookies).build();
    @LocalServerPort int port;
    @Autowired SessionStore sessions;
    // Only Entra's discovery is answered here; every other provider is discovered for real.
    @MockitoSpyBean OidcProvider oidc;
    @Autowired @Qualifier(JDBC_TEMPLATE_IAM) JdbcTemplate jdbc;

    @DynamicPropertySource
    static void localIssuer(DynamicPropertyRegistry properties) throws Exception {
        int port = TestSocketUtils.findAvailableTcpPort();
        properties.add("server.port", () -> port);
        properties.add("chthonios.service.iam.base-url", () -> "http://localhost:" + port);
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        issuer = "http://localhost:" + server.getAddress().getPort();
        for (String realm : List.of("default", "mixed", "manual")) {
            String prefix = "chthonios.service.iam.realms." + realm + ".providers.work.";
            properties.add(prefix + "issuer-uri", () -> issuer);
            properties.add(prefix + "client-id", () -> "iam");
            properties.add(prefix + "groups-from", () -> "claim");
            properties.add(prefix + "admission.allowed-groups", () -> "staff");
        }
        for (int i = 1; i <= 17; i++) {
            String name = "p" + i;
            String prefix = "chthonios.service.iam.realms.many.providers." + name + ".";
            String origin = issuer + "/" + name;
            properties.add(prefix + "issuer-uri", () -> origin);
            properties.add(prefix + "client-id", () -> "iam");
            properties.add(prefix + "groups-from", () -> "claim");
            server.createContext("/" + name + "/.well-known/openid-configuration", exchange -> {
                try (exchange) {
                    byte[] metadata = """
                            {"issuer":"%1$s","authorization_endpoint":"%1$s/auth"}
                            """.formatted(origin).getBytes(UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(200, metadata.length);
                    exchange.getResponseBody().write(metadata);
                }
            });
        }
        var key = new RSAKeyGenerator(2048).keyID("test").generate();
        server.createContext("/", exchange -> {
            try (exchange) {
                String result;
                switch (exchange.getRequestURI().getPath()) {
                    case "/.well-known/openid-configuration" -> result = """
                            {"issuer":"%1$s","authorization_endpoint":"%1$s/auth","token_endpoint":"%1$s/token",
                             "jwks_uri":"%1$s/keys","end_session_endpoint":"%1$s/logout"}
                            """.formatted(issuer).replace("/token", malformed ? "/broken endpoint" : "/token");
                    case "/keys" -> result = "{\"keys\":[" + key.toPublicJWK() + "]}";
                    case "/token" -> {
                        var body = "&" + new String(exchange.getRequestBody().readAllBytes(), UTF_8);
                        if (!BrowserSecrets.digest(param(body, "code_verifier")).equals(param(request, "code_challenge"))
                                || !param(body, "redirect_uri").equals(param(request, "redirect_uri"))) {
                            exchange.sendResponseHeaders(400, -1);
                            return;
                        }
                        String code = param(body, "code");
                        var now = Instant.now();
                        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("test").build(),
                                new JWTClaimsSet.Builder().issuer(code.equals("issuer") ? issuer + "/other" : issuer)
                                        .subject(code.startsWith("tab") ? code : "id")
                                        .audience(code.equals("aud") ? "other" : "iam")
                                        .issueTime(Date.from(now.minusSeconds(30)))
                                        .expirationTime(Date.from(now.plusSeconds(code.equals("expired") ? -1 : 120)))
                                        .claim("nonce", code.equals("nonce") ? "wrong" : param(request, "nonce"))
                                        .claim("groups", List.of(code.equals("removed") ? "visitor" : "staff")).build());
                        try {
                            jwt.sign(new RSASSASigner(code.equals("signature") ? new RSAKeyGenerator(2048).generate() : key));
                        } catch (Exception e) {
                            throw new AssertionError(e);
                        }
                        result = "{\"id_token\":\"" + jwt.serialize() + "\",\"access_token\":\"unused\",\"token_type\":\"Bearer\"}";
                    }
                    default -> throw new AssertionError();
                }
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(outage ? 503 : 200, result.length());
                exchange.getResponseBody().write(result.getBytes(UTF_8));
            }
        });
        server.start();
    }

    @AfterAll static void stop() { server.stop(0); }
    @AfterEach void close() { malformed = outage = false; browser.close(); }

    /** Entra issues {@code oid} only with {@code profile}; no other provider is asked for more than it needs. */
    @Test
    void onlyEntraIsAskedForTheProfileScope() throws Exception {
        String authorize = "https://login.microsoftonline.com/" + TENANT + "/oauth2/v2.0/authorize";
        doReturn(tools.jackson.databind.json.JsonMapper.builder().build().readTree(
                "{\"issuer\":\"" + ENTRA + "\",\"authorization_endpoint\":\"" + authorize + "\"}"))
                .when(oidc).discover(argThat(provider -> provider.issuerUri().toString().equals(ENTRA)));
        String entra = location(send("/realms/entra/login", null));
        assertTrue(entra.startsWith(authorize + "?"), entra);
        assertEquals("openid profile", param(entra, "scope"));
        String other = location(send(ROOT + "/login", null));
        assertTrue(other.startsWith(issuer + "/auth?"), other);
        assertEquals("openid", param(other, "scope"));
    }

    @Test
    void deviceLoginReturnsToCodeEntryAndPreservesAdmission() throws Exception {
        var json = tools.jackson.databind.json.JsonMapper.builder().build();
        var codes = json.readTree(send(ROOT + "/oauth2/device_authorization",
                "client_id=chth-cli&resource=" + IAC + "&scope=iac:read").body());
        String page = ROOT + "/device";
        assertEquals(page, location(send(start("/device") + "&code=good", null)));
        String handle = cookies.getCookieStore().getCookies().stream().filter(c -> c.getName().equals("iam-default"))
                .findFirst().orElseThrow().getValue();
        var session = sessions.resolve("default", handle, false).orElseThrow();
        String review = location(send(page, csrf(send(page, null)) + "&user_code=" + codes.get("user_code").asString()));
        assertEquals(200, send(page, csrf(send(review, null)) + "&decision=allow").statusCode());
        var response = send(ROOT + "/oauth2/token", "grant_type=urn:ietf:params:oauth:grant-type:device_code"
                + "&client_id=chth-cli&device_code=" + codes.get("device_code").asString());
        assertEquals(200, response.statusCode(), response::body);
        var tokens = json.readTree(response.body());
        assertEquals(session.subject(), tokens.get("subject").asString());
        var claims = SignedJWT.parse(tokens.get("access_token").asString()).getJWTClaimsSet();
        assertEquals(session.evidenceId(), claims.getStringClaim("evidence_id"));
        assertEquals(session.evidenceExpiresAt().getEpochSecond(), claims.getLongClaim("evidence_exp"));
    }

    @Test
    void providerErrorsAreTerminalAndStateIsSingleUse() throws Exception {
        for (String code : List.of("issuer", "nonce", "aud", "expired", "signature", "removed", "cancel")) {
            String callback = start("/login");
            failure(send(callback + (code.equals("cancel")
                    ? "&error=access_denied&error_description=sensitive" : "&code=" + code), null), 403);
            failure(send(callback + "&code=good", null), 400);
        }
    }

    private void failure(HttpResponse<String> callback, int status) throws Exception {
        var target = location(callback);
        assertTrue(target.matches(ROOT + "/login/failure/[a-z]+"));
        assertTrue(callback.body().isEmpty());
        var page = send(target, null);
        assertEquals(status, page.statusCode(), page::body);
        assertTrue(page.headers().firstValue("Location").isEmpty());
        assertTrue(page.body().contains("login?switch=true"));
        assertFalse(page.body().contains("sensitive"));
    }

    @Test
    void callbackErrorsStripParametersEvenWhenDiscoveryFails() throws Exception {
        try (var log = CapturedLog.ofFailures(); var audit = new CapturedLog(InteractiveAudit.class)) {
            failure(send(ROOT + "/callback/work?state=sensitive&code=sensitive", null), 400);
            String callback = start("/login");
            malformed = true;
            failure(send(callback + "&code=sensitive", null), 403);
            malformed = false;
            callback = start("/login");
            outage = true;
            failure(send(callback + "&code=sensitive", null), 503);
            assertFalse(log.withCauses().toString().contains("sensitive"));
            assertFalse(audit.withCauses().toString().contains("sensitive"));
        }
    }

    @Test
    void largeChoosersKeepTheFirstAndLastChoicesUsableAcrossTabs() throws Exception {
        var firstTab = providerLinks();
        var secondTab = providerLinks();
        for (String link : List.of(secondTab.getLast(), firstTab.getFirst())) {
            String name = link.substring(link.lastIndexOf('/') + 1, link.indexOf('?'));
            assertTrue(location(send(link, null)).startsWith(issuer + "/" + name + "/auth?"));
            assertEquals(403, send(link, null).statusCode());
        }
        assertEquals(403, send(firstTab.getLast(), null).statusCode());
    }

    @Test
    void aChoiceCannotBeReassignedToAnotherEnabledProvider() throws Exception {
        var links = providerLinks();
        var swapped = links.getLast().split("[?]")[0] + "?" + links.getFirst().split("[?]")[1];
        assertEquals(403, send(swapped, null).statusCode());
    }

    private List<String> providerLinks() throws Exception {
        var page = send("/realms/many/login", null);
        assertEquals(200, page.statusCode(), page::body);
        var links = Pattern.compile("href=\"(/realms/many/providers/[^\"]+)\"").matcher(page.body())
                .results().map(link -> link.group(1)).toList();
        assertEquals(17, links.size());
        return links;
    }

    @Test
    void abandonedChooserVisitsDoNotExhaustTheRequestHeaderBudget() throws Exception {
        for (int i = 0; i < 36; i++) {
            assertEquals(200, send("/realms/mixed/login", null).statusCode());
        }
        var active = cookies.getCookieStore().getCookies();
        assertTrue(active.stream().filter(c -> c.getName().startsWith("form-")).count() <= 16);
        assertTrue(active.stream().filter(c -> c.getName().startsWith("oidc-")).count() <= 16);
    }

    @Test
    void bindsBrowserAndPreservesAuthorizationThroughConsent() throws Exception {
        String verifier = BrowserSecrets.random();
        String callback = start("/oauth2/authorize?response_type=code&client_id=reader&scope=iac:read&resource=" + IAC
                + "&redirect_uri=https://reader.test/login&state=original&code_challenge_method=S256&code_challenge="
                + BrowserSecrets.digest(verifier)) + "&code=good";
        try (var other = HttpClient.newHttpClient()) {
            failure(other.send(HttpRequest.newBuilder(uri(callback)).build(), HttpResponse.BodyHandlers.ofString()), 400);
        }
        var resume = location(send(callback, null));
        assertTrue(resume.startsWith(ROOT + "/oauth2/authorize?resume="));
        var consent = send(resume, null);
        assertTrue(consent.body().contains("Approve access"), consent::body);
        var switchLink = Pattern.compile("href=\"([^\"]+authorize\\?switch=[^\"]+)\"").matcher(consent.body());
        assertTrue(switchLink.find());
        var chooser = send(switchLink.group(1), null);
        assertTrue(chooser.body().contains("providers/work"));
        assertEquals(400, send(switchLink.group(1), null).statusCode());
        var redirect = location(send(ROOT + "/consent", csrf(consent) + "&decision=allow"));
        assertTrue(redirect.startsWith("https://reader.test/login?code="));
        assertEquals("original", param(redirect, "state"));
        var token = send(ROOT + "/oauth2/token", "grant_type=authorization_code&client_id=reader&code="
                + param(redirect, "code") + "&code_verifier=" + verifier + "&redirect_uri=https://reader.test/login");
        assertEquals(200, token.statusCode());
        assertTrue(token.body().contains("access_token"));
        failure(send(callback, null), 400);
    }

    @Test
    void bothTabsResumeExactlyOnceWhenCallbacksFinishInReverseOrder() throws Exception {
        var first = tab("first");
        var second = tab("second");
        var secondResume = second.finish("tab-shared");
        var firstResume = first.finish("tab-shared");
        var secondConsent = send(secondResume, null);
        var firstConsent = send(firstResume, null);
        assertEquals(200, secondConsent.statusCode(), secondConsent::body);
        assertEquals(200, firstConsent.statusCode(), firstConsent::body);
        assertEquals("second", param(location(send(ROOT + "/consent", csrf(secondConsent) + "&decision=allow")), "state"));
        assertEquals("first", param(location(send(ROOT + "/consent", csrf(firstConsent) + "&decision=allow")), "state"));
        assertEquals(400, send(secondResume, null).statusCode());
        assertEquals(400, send(firstResume, null).statusCode());
    }

    @Test
    void oneAccountCannotResumeAnotherAccountsAuthorization() throws Exception {
        var first = tab("first");
        var second = tab("second");
        var old = second.finish("tab-second");
        var current = first.finish("tab-first");
        assertEquals(400, send(old, null).statusCode());
        var consent = send(current, null);
        assertEquals("first", param(location(send(ROOT + "/consent", csrf(consent) + "&decision=allow")), "state"));
    }

    private Tab tab(String state) throws Exception {
        String callback = start("/oauth2/authorize?response_type=code&client_id=reader&scope=iac:read&resource=" + IAC
                + "&redirect_uri=https://reader.test/login&state=" + state + "&code_challenge_method=S256&code_challenge="
                + BrowserSecrets.digest(BrowserSecrets.random()));
        String authorization = request;
        return code -> {
            request = authorization;
            return location(send(callback + "&code=" + code, null));
        };
    }

    private interface Tab {
        String finish(String code) throws Exception;
    }

    @Test
    void chooserAndLogoutAlwaysPermitManualSignIn() throws Exception {
        var manual = send("/realms/manual/login", null);
        assertTrue(manual.body().contains("providers/work"));
        var mixed = send("/realms/mixed/login", null);
        assertTrue(mixed.body().contains("providers/work") && mixed.body().contains("password"));
        var chooser = send(ROOT + "/login?switch=true", null);
        assertTrue(chooser.body().contains("providers/work"));
        assertFalse(chooser.body().contains("name=\"password\""));
        var link = Pattern.compile("href=\"([^\"]+/providers/work[^\"]+)\"").matcher(chooser.body());
        assertTrue(link.find());
        assertEquals("select_account", param(location(send(link.group(1), null)), "prompt"));
        for (boolean fail : List.of(false, true)) {
            location(send(start("/login") + "&code=good", null));
            var handle = cookies.getCookieStore().getCookies().stream().filter(c -> c.getName().equals("iam-default"))
                    .findFirst().orElseThrow().getValue();
            assertTrue(sessions.resolve("default", handle, false).orElseThrow().subject().startsWith("external-"));
            outage = fail;
            var logout = location(send(ROOT + "/logout", csrf(send(ROOT + "/login", null))));
            assertTrue(sessions.resolve("default", handle, false).isEmpty());
            if (fail) {
                assertTrue(send(logout, null).body().contains("may still be active"));
            } else {
                assertTrue(logout.startsWith(issuer + "/logout?"));
                assertEquals(uri(ROOT + "/signed-out").toString(), param(logout, "post_logout_redirect_uri"));
                String back = ROOT + "/signed-out?state=" + param(logout, "state");
                assertEquals(200, send(back, null).statusCode());
                assertEquals(400, send(back, null).statusCode());
            }
        }
    }

    @Test
    void rejectsWrongRegistrationAndIssuerBeforeExchange() throws Exception {
        String path = start("/login") + "&code=good";
        failure(send(path.replace("callback/work", "callback/unregistered"), null), 400);
        failure(send(start("/login") + "&code=good&iss=other", null), 400);
    }

    @Test
    void expiredEvidenceRequiresFreshAuthenticationBeforeCleanup() throws Exception {
        location(send(start("/login") + "&code=good", null));
        var handle = cookies.getCookieStore().getCookies().stream().filter(c -> c.getName().equals("iam-default"))
                .findFirst().orElseThrow().getValue();
        var session = sessions.resolve("default", handle, false).orElseThrow();
        jdbc.update("update browser_sessions set evidence_exp = 1, idle_expires = 1 where id = ?", session.id());
        var expired = send(ROOT + "/login", null);
        assertEquals(401, expired.statusCode(), expired::body);
        assertTrue(expired.body().contains("expired"));
        assertTrue(sessions.resolve("default", handle, false).isEmpty());
    }

    @Test
    void changedLinkRevokesTheSession() throws Exception {
        location(send(start("/login") + "&code=good", null));
        var handle = cookies.getCookieStore().getCookies().stream().filter(c -> c.getName().equals("iam-default"))
                .findFirst().orElseThrow().getValue();
        var session = sessions.resolve("default", handle, false).orElseThrow();
        jdbc.update("update external_identities set provider = 'deleted' where subject = ?", session.subject());
        try {
            var denied = send(ROOT + "/login", null);
            assertEquals(403, denied.statusCode(), denied::body);
            assertTrue(sessions.resolve("default", handle, false).isEmpty());
        } finally {
            jdbc.update("update external_identities set provider = 'work' where subject = ?", session.subject());
        }
    }

    private String start(String path) throws Exception {
        request = location(send(ROOT + path, null));
        assertTrue(request.startsWith(issuer + "/auth?"));
        assertEquals("S256", param(request, "code_challenge_method"));
        return ROOT + "/callback/work?state=" + param(request, "state");
    }

    private static String param(String url, String name) {
        var matcher = Pattern.compile("[?&]" + name + "=([^&]+)").matcher(url);
        assertTrue(matcher.find());
        return URLDecoder.decode(matcher.group(1), UTF_8);
    }

    private static String csrf(HttpResponse<String> page) {
        var token = Pattern.compile("name=\"_csrf\" value=\"([^\"]+)\"").matcher(page.body());
        assertTrue(token.find());
        return "_csrf=" + token.group(1);
    }

    private static String location(HttpResponse<String> response) {
        assertEquals(303, response.statusCode(), response::body);
        return response.headers().firstValue("Location").orElseThrow();
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    private HttpResponse<String> send(String path, String form) throws Exception {
        var builder = HttpRequest.newBuilder(uri(path));
        if (form != null) {
            builder.header("Content-Type", "application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(form));
        }
        return browser.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }
}
