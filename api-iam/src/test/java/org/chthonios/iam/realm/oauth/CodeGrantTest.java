package org.chthonios.iam.realm.oauth;

import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.RealmContext;
import org.chthonios.iam.realm.Realms;
import org.chthonios.iam.realm.browser.BrowserSecrets;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.server.authorization.context.AuthorizationServerContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.TestSocketUtils;
import tools.jackson.databind.json.JsonMapper;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAM;
import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.chthonios.iam.realm.oauth.OAuthCalls.IAC;
import static org.chthonios.iam.realm.oauth.OAuthCalls.claims;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "chthonios.service.iam.api.path=",
        "chthonios.service.iam.realms.default.interactive.clients[0].id=reader",
        "chthonios.service.iam.realms.default.interactive.clients[0].grants=authorization_code",
        "chthonios.service.iam.realms.default.interactive.clients[0].redirect-uris=https://reader.test/login",
        "chthonios.service.iam.realms.default.interactive.clients[0].resources=" + IAC,
        "chthonios.service.iam.realms.default.interactive.clients[0].scopes=iac:read,iac:write,openid",
        "chthonios.service.iam.realms.default.interactive.clients[1].id=another",
        "chthonios.service.iam.realms.default.interactive.clients[1].grants=authorization_code",
        "chthonios.service.iam.realms.default.interactive.clients[1].redirect-uris=https://reader.test/login",
        "chthonios.service.iam.realms.default.interactive.clients[1].resources=" + IAC,
        "chthonios.service.iam.realms.default.interactive.clients[1].scopes=iac:read,iac:write,openid,custom:report"
})
@ActiveProfiles({PROFILE_IN_MEMORY, "realms"})
@DirtiesContext
class CodeGrantTest {

    private static final String ROOT = "/realms/default";
    private static final String CALLBACK = "https://reader.test/login";
    private static final String VERIFIER = BrowserSecrets.random();
    private static final String READ = "openid+iac:read";
    private final HttpClient browser = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
    private final JsonMapper json = JsonMapper.builder().build();

    @DynamicPropertySource
    static void localIssuer(DynamicPropertyRegistry properties) {
        int port = TestSocketUtils.findAvailableTcpPort();
        properties.add("server.port", () -> port);
        properties.add("chthonios.service.iam.base-url", () -> "http://localhost:" + port);
    }

    @LocalServerPort
    int port;
    @Autowired
    @Qualifier(JDBC_TEMPLATE_IAM)
    JdbcTemplate jdbc;

    @Autowired
    Realms realms;
    @Autowired
    CodeGrant codes;

    @AfterEach
    void close() {
        browser.close();
        jdbc.update("delete from browser_consents");
    }

    @Test
    void discoveryIncludesAdditionalCodeClientScopesOnce() throws Exception {
        var response = send(ROOT + "/.well-known/openid-configuration", null);
        assertEquals(200, response.statusCode());
        var scopes = json.readTree(response.body()).path("scopes_supported");
        assertEquals(List.of("custom:report", "iac:read", "iac:write", "iam:tokens", "openid"),
                scopes.valueStream().map(value -> value.asString()).toList());
    }

    @Test
    void codeIsSingleUseAndBoundToClient() throws Exception {
        String code = approved();
        assertEquals("invalid_grant", error(redeem(code, BrowserSecrets.random(), CALLBACK)));
        assertEquals("invalid_grant", error(redeem(code, VERIFIER, CALLBACK + "/")));
        assertEquals("invalid_grant", error(send(ROOT + "/oauth2/token",
                exchange(code, VERIFIER, CALLBACK).replace("reader&", "another&"))));
        var response = redeem(code, VERIFIER, CALLBACK);
        assertEquals(200, response.statusCode(), response::body);
        var body = json.readTree(response.body());
        String access = body.get("access_token").asString();
        String id = body.get("id_token").asString();
        assertEquals("dual", claims(access).get("sub"));
        assertEquals("reader", claims(access).get("azp"));
        assertEquals(List.of(IAC), OAuthCalls.audience(access));
        assertEquals(List.of("reader"), OAuthCalls.audience(id));
        assertEquals("random", claims(id).get("nonce"));
        assertEquals("id", claims(id).get("token_use"));
        assertEquals("dual", json.readTree(userInfo(access).body()).get("sub").asString());
        assertEquals(401, userInfo(id).statusCode());
        assertTrue(introspect(access));
        assertFalse(introspect(id));
        assertEquals("invalid_grant", error(redeem(code, VERIFIER, CALLBACK)));
        assertFalse(body.has("refresh_token"));
    }

    @Test
    void consentIsRememberedUntilExpansionAndDenialPreservesState() throws Exception {
        approved();
        assertEquals(303, send(authorize(READ), null).statusCode());
        var expanded = send(authorize(READ + "+iac:write"), null);
        assertTrue(expanded.body().contains("iac:write"));
        assertEquals(403, send(ROOT + "/consent", "decision=allow").statusCode());
        String form = csrf(expanded) + "&decision=deny";
        String denied = location(send(ROOT + "/consent", form));
        assertTrue(denied.startsWith(CALLBACK + "?error=access_denied&state=a%26b%2Bc&iss="));
        assertEquals(403, send(ROOT + "/consent", form).statusCode());
        assertEquals(200, send(authorize(READ + "+iac:write"), null).statusCode());
    }

    @Test
    void firstPartySkipsConsentButCannotRedeemAtPublicTokenEndpoint() throws Exception {
        String callback = "https://compute.example.org/iac/login/callback";
        String path = authorize(READ).replace("reader&", "iac-browser-compute&")
                .replace(CALLBACK, callback).replace(IAC, "https://compute.example.org");
        String redirect = location(signIn(path));
        assertTrue(redirect.startsWith(callback + "?code="));
        String request = exchange(code(redirect), VERIFIER, callback).replace("reader&", "iac-browser-compute&");
        assertEquals("invalid_client", error(send(ROOT + "/oauth2/token", request)));
        AuthorizationServerContextHolder.setContext(new RealmContext(realms.find("default").orElseThrow(), null));
        try {
            String client = "iac-browser-compute";
            URI uri = URI.create(callback);
            assertThrows(OAuth2AuthenticationException.class,
                    () -> codes.redeem(code(redirect), client, uri, VERIFIER, "another", "random"));
            assertThrows(OAuth2AuthenticationException.class,
                    () -> codes.redeem(code(redirect), client, uri, VERIFIER, "a&b+c", "another"));
            var grant = codes.redeem(code(redirect), client, uri, VERIFIER, "a&b+c", "random").grant();
            assertEquals("dual", grant.subject());
            assertEquals("https://compute.example.org", grant.resource());
        } finally {
            AuthorizationServerContextHolder.resetContext();
        }
    }

    @Test
    void refusesUnregisteredRedirectAndPlainChallengeBeforeLogin() throws Exception {
        for (String path : List.of(authorize(READ).replace(CALLBACK, CALLBACK + "/"),
                authorize(READ).replace("S256", "plain"), authorize(READ) + "&state=other")) {
            var reply = send(path, null);
            assertEquals(400, reply.statusCode());
            assertTrue(reply.headers().firstValue("Location").isEmpty());
        }
    }

    @Test
    void onlyOneConcurrentExchangeSucceeds() throws Exception {
        String code = approved();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            Callable<Integer> call = () -> redeem(code, VERIFIER, CALLBACK).statusCode();
            var replies = pool.invokeAll(List.of(call, call));
            assertEquals(List.of(200, 400), List.of(replies.getFirst().get(), replies.getLast().get())
                    .stream().sorted().toList());
        }
    }

    @Test
    void changedIssuerAndRevokedSessionCannotRedeem() throws Exception {
        String code = approved();
        var original = realms.find("default").orElseThrow();
        var changed = new Realm(original.name(), "https://other.example.org", original.algorithm(),
                original.passwordForToken(), original.users(), original.stores());
        AuthorizationServerContextHolder.setContext(new RealmContext(changed, null));
        try {
            var error = assertThrows(OAuth2AuthenticationException.class,
                    () -> codes.redeem(code, "reader", URI.create(CALLBACK), VERIFIER));
            assertEquals("invalid_grant", error.getError().getErrorCode());
        } finally {
            AuthorizationServerContextHolder.resetContext();
        }
        var account = send(ROOT + "/login", null);
        assertEquals(303, send(ROOT + "/logout", csrf(account)).statusCode());
        assertEquals("invalid_grant", error(redeem(code, VERIFIER, CALLBACK)));
    }

    @Test
    void expiredCodeFailsAndNonOpenIdScopeDoesNotGiveProfileAccess() throws Exception {
        String first = approved();
        assertEquals(1, jdbc.update("update browser_codes set expires_at = 0 where code_digest = ?",
                BrowserSecrets.digest(first)));
        assertEquals("invalid_grant", error(redeem(first, VERIFIER, CALLBACK)));
        String next = code(location(send(authorize("iac:read"), null)));
        var body = json.readTree(redeem(next, VERIFIER, CALLBACK).body());
        assertFalse(body.has("id_token"));
        assertEquals(403, userInfo(body.get("access_token").asString()).statusCode());
    }

    private String approved() throws Exception {
        var consent = signIn(authorize(READ));
        assertTrue(consent.body().contains("reader"));
        return code(location(send(ROOT + "/consent", csrf(consent) + "&decision=allow")));
    }

    private HttpResponse<String> signIn(String path) throws Exception {
        var login = send(path, null);
        String next = location(send(ROOT + "/login", csrf(login) + "&username=dual&password=filepass"));
        return send(next, null);
    }

    private String authorize(String scope) {
        return ROOT + "/oauth2/authorize?response_type=code&client_id=reader&redirect_uri=" + CALLBACK
                + "&resource=" + IAC + "&scope=" + scope + "&nonce=random&state=a%26b%2Bc"
                + "&code_challenge_method=S256&code_challenge=" + BrowserSecrets.digest(VERIFIER);
    }

    private String exchange(String code, String verifier, String callback) {
        return "grant_type=authorization_code&client_id=reader&code=" + code + "&code_verifier=" + verifier
                + "&redirect_uri=" + callback;
    }

    private HttpResponse<String> redeem(String code, String verifier, String callback) throws Exception {
        return send(ROOT + "/oauth2/token", exchange(code, verifier, callback));
    }

    private HttpResponse<String> userInfo(String token) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + ROOT + "/userinfo"))
                .header("Authorization", "Bearer " + token);
        return browser.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private boolean introspect(String token) throws Exception {
        var result = send(ROOT + "/oauth2/introspect", "client_id=iac&client_secret=iac-secret&token=" + token);
        assertEquals(200, result.statusCode(), result::body);
        return json.readTree(result.body()).get("active").asBoolean();
    }

    private String error(HttpResponse<String> reply) {
        return json.readTree(reply.body()).get("error").asString();
    }

    private static String code(String location) {
        return location.split("code=")[1].split("&")[0];
    }

    private static String location(HttpResponse<String> reply) {
        assertEquals(303, reply.statusCode(), reply::body);
        return reply.headers().firstValue("Location").orElseThrow();
    }

    private String csrf(HttpResponse<String> form) {
        assertEquals(200, form.statusCode(), form::body);
        var token = Pattern.compile("name=\"_csrf\" value=\"([^\"]+)\"").matcher(form.body());
        assertTrue(token.find(), form::body);
        return "_csrf=" + token.group(1);
    }

    private static String header(HttpResponse<?> response, String name) {
        return response.headers().firstValue(name).orElseThrow();
    }

    private HttpResponse<String> send(String path, String form) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        if (form != null) {
            request.header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(form));
        }
        return browser.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
