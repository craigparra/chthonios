package org.chthonios.iam.realm.oauth;

import org.chthonios.iam.realm.RealmContext;
import org.chthonios.iam.realm.RealmProperties;
import org.chthonios.iam.realm.Realms;
import org.chthonios.iam.realm.access.AccessService;
import org.chthonios.iam.realm.access.TargetPolicy;
import org.chthonios.iam.realm.browser.BrowserSecrets;
import org.chthonios.iam.realm.browser.SessionStore;
import org.chthonios.iam.realm.user.MembershipEvidence;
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
import tools.jackson.databind.ObjectMapper;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAM;
import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.ldap.embedded.port=0",
        "chthonios.service.iam.applications.context.public-root=https://context.example.org/iac",
        "chthonios.service.iam.applications.context.machine-client=context",
        "chthonios.service.iam.applications.context.audience=https://compute.example.org",
        "chthonios.service.iam.applications.context.realms=default",
        "chthonios.service.iam.applications.compute.realms=default,partners",
        "chthonios.service.iam.applications.storage.public-root=https://storage.example.org/iac",
        "chthonios.service.iam.applications.storage.machine-client=storage",
        "chthonios.service.iam.applications.storage.audience=" + OAuthCalls.IAC,
        "chthonios.service.iam.applications.storage.realms=default",
        "chthonios.service.iam.api.path="
})
@ActiveProfiles({PROFILE_IN_MEMORY, "realms"})
@DirtiesContext
class DeviceGrantTest {

    private static final String ROOT = "/realms/default";
    private static final String LOGIN = ROOT + "/login";
    private static final String CREDENTIALS = "&username=DUAL&password=filepass";
    private static final String PAGE = ROOT + "/device";
    private static final String CLI = "chth-cli";
    private static final String RESOURCE = "https://compute.example.org";
    private static final String GRANT = "urn:ietf:params:oauth:grant-type:device_code";

    @Autowired Realms realms;
    @Autowired ObjectMapper json;
    @Autowired @Qualifier(JDBC_TEMPLATE_IAM) JdbcTemplate jdbc;
    @Autowired BrowserSecrets secrets;
    @Autowired InteractiveClients clients;
    @Autowired AccessService access;
    @Autowired TargetPolicy targets;
    @Autowired RealmProperties properties;
    @Autowired MembershipEvidence.Check admission;
    private final Instant now = Instant.now();

    private final CookieManager cookies = new CookieManager();
    private final HttpClient browser = HttpClient.newBuilder().cookieHandler(cookies).build();

    @DynamicPropertySource
    static void localIssuer(DynamicPropertyRegistry properties) {
        int port = TestSocketUtils.findAvailableTcpPort();
        properties.add("server.port", () -> port);
        properties.add("chthonios.service.iam.base-url", () -> "http://localhost:" + port);
    }

    @LocalServerPort
    int port;
    @Autowired
    SessionStore sessions;

    @AfterEach
    void close() {
        browser.close();
    }

    private void realm(String name) {
        AuthorizationServerContextHolder.setContext(new RealmContext(realms.find(name).orElseThrow(), null));
    }

    @Test
    void ssoNeverApprovesADevice() throws Exception {
        var fixed = replica(0);
        realm("default");
        var cookie = sessions.open("default", "dual", false);
        try {
            var codes = fixed.begin(CLI, RESOURCE, Set.of("iac:read"), false);
            assertEquals("authorization_pending", error(() -> fixed.poll(CLI, codes.deviceCode())));
            assertEquals("slow_down", error(() -> fixed.poll(CLI, codes.deviceCode())));
            fixed.decide(codes.userCode(), cookie, true);
            assertEquals("slow_down", error(() -> fixed.poll(CLI, codes.deviceCode())));
            var fresh = fixed.begin(CLI, RESOURCE, Set.of("iac:read"), false);
            fixed.decide(fresh.userCode(), cookie, true);
            Callable<String> poll = () -> {
                realm("default");
                try {
                    return fixed.poll(CLI, fresh.deviceCode()).subject();
                } catch (OAuth2AuthenticationException ex) {
                    return ex.getError().getErrorCode();
                } finally {
                    AuthorizationServerContextHolder.resetContext();
                }
            };
            try (var pool = Executors.newFixedThreadPool(2)) {
                var results = pool.invokeAll(List.of(poll, poll));
                assertEquals(Set.of("dual", "invalid_grant"), Set.of(results.getFirst().get(), results.getLast().get()));
            }
            assertEquals("invalid_grant", error(() -> fixed.poll(CLI, fresh.deviceCode())));
        } finally {
            sessions.revoke("default", cookie, false);
            AuthorizationServerContextHolder.resetContext();
        }
    }

    private DeviceGrant replica(int seconds) {
        return new DeviceGrant(jdbc, Clock.fixed(now.plusSeconds(seconds), ZoneOffset.UTC), secrets, sessions,
                clients, access, targets, properties, admission);
    }

    @Test
    void anotherReplicaEnforcesTheIncreasingIntervalDenialAndExpiry() {
        realm("default");
        var cookie = sessions.open("default", "dual", false);
        try {
            var first = replica(0).begin(CLI, RESOURCE, Set.of("iac:read"), false);
            String code = first.deviceCode();
            assertEquals("invalid_grant", error(() -> replica(0).poll("other", code)));
            realm("partners");
            var partnerCookie = sessions.open("partners", "bob", false);
            try {
                var own = replica(0).begin(CLI, RESOURCE, Set.of("iac:read"), false);
                assertEquals("invalid_grant", error(() -> replica(0).poll(CLI, code)));
                assertEquals("invalid_grant", error(() -> replica(0).decide(first.userCode(), partnerCookie, true)));
                assertEquals("invalid_grant", error(() -> replica(0).decide(first.userCode(), partnerCookie, false)));
                replica(0).decide(own.userCode(), partnerCookie, false);
                assertEquals("access_denied", error(() -> replica(0).poll(CLI, own.deviceCode())));
            } finally {
                sessions.revoke("partners", partnerCookie, false);
            }
            realm("default");
            assertEquals("authorization_pending", error(() -> replica(0).poll(CLI, code)));
            assertEquals("slow_down", error(() -> replica(4).poll(CLI, code)));
            assertEquals("authorization_pending", error(() -> replica(14).poll(CLI, code)));
            assertEquals("slow_down", error(() -> replica(23).poll(CLI, code)));
            replica(24).decide(first.userCode(), cookie, false);
            assertEquals("invalid_grant", error(() -> replica(25).decide(first.userCode(), cookie, true)));
            assertEquals("access_denied", error(() -> replica(38).poll(CLI, code)));
            assertEquals("invalid_grant", error(() -> replica(39).poll(CLI, code)));
            var second = replica(0).begin(CLI, RESOURCE, Set.of("iac:read"), false);
            replica(599).decide(second.userCode(), cookie, true);
            assertEquals("expired_token", error(() -> replica(600).poll(CLI, second.deviceCode())));
        } finally {
            sessions.revoke("default", cookie, false);
            AuthorizationServerContextHolder.resetContext();
        }
    }

    @Test
    void guessingLimitSurvivesNewSessions() {
        realm("default");
        String first = sessions.open("default", "filebob", false);
        String second = sessions.open("default", "filebob", false);
        try {
            var codes = replica(0).begin(CLI, OAuthCalls.IAM, Set.of("iam:tokens"), false);
            for (int i = 0; i < 5; ++i) {
                assertEquals("invalid_grant", error(() -> replica(0).review("wrong", first)));
            }
            assertEquals("invalid_grant", error(() -> replica(1).review(codes.userCode(), second)));
            assertEquals(OAuthCalls.IAM, replica(60).review(codes.userCode(), second).resource());
            replica(60).decide(codes.userCode(), second, true);
            assertEquals(Set.of("iam:tokens"), replica(61).poll(CLI, codes.deviceCode()).scopes());
        } finally {
            sessions.revoke("default", first, true);
            AuthorizationServerContextHolder.resetContext();
        }
    }

    private String error(Runnable call) {
        return assertThrows(OAuth2AuthenticationException.class, call::run).getError().getErrorCode();
    }

    @Test
    void reviewShowsEveryApplicationSharingTheAudienceAndNoOtherTargets() throws Exception {
        assertEquals(PAGE, header(send(LOGIN, csrf(send(PAGE, null)) + CREDENTIALS), "Location"));
        for (String audience : List.of(RESOURCE, OAuthCalls.IAC, OAuthCalls.IAM)) {
            String scope = audience.equals(OAuthCalls.IAM) ? "iam:tokens" : "iac:read";
            var response = send(ROOT + "/oauth2/device_authorization",
                    "client_id=chth-cli&resource=" + audience + "&scope=" + scope);
            assertEquals(200, response.statusCode(), response::body);
            String code = json.readTree(response.body()).get("user_code").asString();
            var enter = send(PAGE, csrf(send(PAGE, null)) + "&user_code=" + code);
            var review = send(header(enter, "Location"), null);
            assertEquals(200, review.statusCode(), review::body);
            assertTrue(review.body().contains(audience));
            assertEquals(RESOURCE.equals(audience), review.body().contains(">compute<"));
            assertEquals(RESOURCE.equals(audience), review.body().contains(">context<"));
            assertEquals(OAuthCalls.IAC.equals(audience), review.body().contains(">storage<"));
            assertEquals(OAuthCalls.IAM.equals(audience), review.body().contains(">IAM<"));
        }
    }

    @Test
    void approvalNeedsItsOwnFormAndReturnsOnlyTheSelectedAudience() throws Exception {
        String begin = ROOT + "/oauth2/device_authorization";
        String request = "client_id=chth-cli&resource=" + RESOURCE + "&scope=iac:read+iac:write";
        assertEquals(400, send(begin, request + "&remember=true").statusCode());
        assertEquals(400, send(begin, request.replace("iac:read+iac:write", "iam:tokens")).statusCode());
        assertEquals(400, send(begin, request.replace(RESOURCE, "https://other.example.org")).statusCode());
        assertEquals(400, send(begin, request + "&resource=other").statusCode());
        var response = send(begin, request);
        assertEquals(200, response.statusCode(), response::body);
        var codes = json.readTree(response.body());
        assertEquals("http://localhost:" + port + PAGE, codes.get("verification_uri").asString());
        assertEquals(600, codes.get("expires_in").asInt());
        assertEquals(5, codes.get("interval").asInt());
        String user = codes.get("user_code").asString();
        String device = codes.get("device_code").asString();
        var login = send(LOGIN, csrf(send(PAGE, null)) + CREDENTIALS);
        assertEquals(PAGE, header(login, "Location"));
        assertEquals(403, send(PAGE, "user_code=" + user + "&decision=allow").statusCode());
        var enter = send(PAGE, csrf(send(PAGE, null)) + "&user_code=" + user);
        assertEquals(303, enter.statusCode(), enter::body);
        assertFalse(header(enter, "Location").contains(user));
        var review = send(header(enter, "Location"), null);
        for (String field : List.of("dual", RESOURCE, "iac:read", CLI, user, "default")) {
            assertTrue(review.body().contains(field), review::body);
        }
        assertFalse(review.body().contains(device));
        String approve = csrf(review) + "&decision=allow";
        assertEquals(200, send(PAGE, approve).statusCode());
        assertEquals(403, send(PAGE, approve).statusCode());
        String poll = "grant_type=" + GRANT + "&client_id=chth-cli&device_code=" + device;
        String endpoint = ROOT + "/oauth2/token";
        assertEquals(400, send(endpoint, poll + "&resource=other").statusCode());
        var reply = send(endpoint, poll);
        assertEquals(200, reply.statusCode(), reply::body);
        var tokens = json.readTree(reply.body());
        assertEquals("dual", tokens.get("subject").asString());
        String jwt = tokens.get("access_token").asString();
        assertEquals(List.of(RESOURCE), OAuthCalls.audience(jwt));
        assertEquals(GRANT, OAuthCalls.claims(jwt).get("grant_type"));
        assertEquals("iac:read", tokens.get("scope").asString());
        assertEquals(400, send(endpoint, poll).statusCode());
        assertEquals(303, send(ROOT + "/logout", csrf(send(LOGIN, null))).statusCode());
        assertEquals(200, send(endpoint, "client_id=chth-cli&grant_type=refresh_token&refresh_token="
                + tokens.get("refresh_token").asString()).statusCode());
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
