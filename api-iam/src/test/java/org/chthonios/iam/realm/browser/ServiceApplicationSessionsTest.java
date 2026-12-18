package org.chthonios.iam.realm.browser;

import com.nimbusds.jwt.SignedJWT;
import org.chthonios.core.sdk.BrowserIam;
import org.chthonios.core.sdk.Iam;
import org.chthonios.iam.realm.access.ApplicationCatalog;
import org.chthonios.iam.realm.access.TargetPolicy;
import org.chthonios.iam.realm.oauth.InteractiveClients;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.TestSocketUtils;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Set;

import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAM;
import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.chthonios.iam.realm.oauth.OAuthCalls.IAC;
import static org.chthonios.iam.realm.oauth.OAuthCalls.IAM;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A browser application that is not IAC, declared beside the implicit {@code iac} application, signs people in for its
 * own scopes only.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "chthonios.service.iam.api.path=",
        "chthonios.service.iam.queue.realms.uri=direct:serviceApplicationTest",
        "chthonios.service.iam.queue.realms.uri.sdk=direct:serviceApplicationTest",
        "chthonios.service.iam.realms.default.sources=file,db",
        "chthonios.service.iam.realms.default.users[0].username=dora",
        // filepass
        "chthonios.service.iam.realms.default.users[0].password={bcrypt}$2a$10$7hVuolZ56ZSJdRPRJEbrxeblduB/K9r/L7r.dl.XvNsKA6Fj/.XD6",
        "chthonios.service.iam.realms.default.clients[0].id=iac",
        // iac-secret
        "chthonios.service.iam.realms.default.clients[0].secret={bcrypt}$2a$10$ANzPFKV8vqgxkQVmRVthKOMneMfUqz3tYXrXh9FdzwSAfiJb8fmX6",
        "chthonios.service.iam.realms.default.clients[0].audiences=" + IAM,
        "chthonios.service.iam.realms.default.clients[0].scopes=iam:groups",
        "chthonios.service.iam.realms.default.clients[1].id=user-gateway",
        // viewer-secret
        "chthonios.service.iam.realms.default.clients[1].secret={bcrypt}$2a$10$dgNDlu6gozMo4Q4.yqoW5.XXUkvX0gZnzZpXCPHaa0sGXH5pTxEwq",
        "chthonios.service.iam.realms.default.clients[1].audiences=" + IAM,
        "chthonios.service.iam.realms.default.clients[1].scopes=iam:groups",
        "chthonios.service.iac.base-url=https://platform.example.org/iac",
        "chthonios.service.iam.applications.user.public-root=https://users.example.org/user",
        "chthonios.service.iam.applications.user.audience=" + ServiceApplicationSessionsTest.USER,
        "chthonios.service.iam.applications.user.machine-client=user-gateway",
        "chthonios.service.iam.applications.user.realms=default",
        "chthonios.service.iam.applications.user.scopes=user:self"
})
@ActiveProfiles(PROFILE_IN_MEMORY)
@DirtiesContext
class ServiceApplicationSessionsTest {

    static final String USER = "https://service-user-v1.dev.chthonios.org";
    private static final String CONNECT = "/user/connect/default/gitlab";
    private static final String RESOURCES = "/iac/namespaces/dev";
    private static int port;

    @DynamicPropertySource
    static void localIssuer(DynamicPropertyRegistry properties) {
        port = TestSocketUtils.findAvailableTcpPort();
        properties.add("server.port", () -> port);
        properties.add("chthonios.service.iam.base-url", () -> "http://localhost:" + port);
    }

    @Autowired Iam bus;
    @Autowired SessionStore sessions;
    @Autowired InteractiveClients clients;
    @Autowired ApplicationCatalog catalog;
    @Autowired TargetPolicy targets;
    @Autowired @Qualifier(JDBC_TEMPLATE_IAM) JdbcTemplate jdbc;
    private BrowserIam iac;
    private BrowserIam user;
    private String parent;

    @BeforeEach
    void signIn() {
        iac = new BrowserIam(bus, "iac", "iac-secret");
        user = new BrowserIam(bus, "user-gateway", "viewer-secret");
        // dora holds more on the user audience than the user application declares, and IAC scopes are shipped.
        jdbc.update("insert into realm_grants(id,realm,kind,name,audience) values(-7,'default','user','dora',?)", USER);
        jdbc.update("insert into realm_grant_scopes(grant_id,scope) values(-7,'user:directory'),(-7,'user:profile')");
        parent = sessions.open("default", "dora", false);
    }

    @AfterEach
    void reset() {
        jdbc.update("delete from realm_grant_scopes where grant_id=-7");
        jdbc.update("delete from realm_grants where id=-7");
        sessions.revoke("default", parent, false);
    }

    @Test
    void theServiceBrowserClientAsksOnlyForItsOwnScopes() {
        var browser = clients.find("default", "iac-browser-user").orElseThrow();
        assertEquals(Set.of("openid", "user:self"), browser.getScopes());
        assertEquals(Set.of("https://users.example.org/user/login/callback"), browser.getRedirectUris());
        assertEquals(Set.of(USER), InteractiveClients.resources(browser));
    }

    @Test
    void declaringItLeavesTheImplicitIacApplicationAlone() {
        var app = catalog.require("default", "iac");
        assertEquals(Set.of("iac:read", "iac:write"), app.scopes());
        assertEquals(URI.create("https://platform.example.org/iac/login/callback"), app.callback());
        var browser = clients.find("default", "iac-browser").orElseThrow();
        assertEquals(Set.of("openid", "iac:read", "iac:write"), browser.getScopes());
        assertEquals(Set.of(app.callback().toString()), browser.getRedirectUris());
        assertEquals(Set.of(IAC), InteractiveClients.resources(browser));
        // The CLI stays an IAC and IAM client: the user audience is not one of its resources.
        var cli = clients.find("default", "chth-cli").orElseThrow();
        assertEquals(Set.of(IAM, IAC), InteractiveClients.resources(cli));
        assertEquals(Set.of("iam:tokens", "iac:read", "iac:write"), cli.getScopes());
        assertEquals(Set.of(IAC), catalog.iacAudiences());
        assertFalse(targets.validGrant(USER, Set.of("iac:read")));
    }

    @Test
    void aServiceSignInGrantsOnlyTheDeclaredScopes() throws Exception {
        String handle = signIn(user, "user", CONNECT, "https://users.example.org/user/login/callback");
        assertEquals(403, iac.resolve("default", handle).status());
        var jwt = token(user.resolve("default", handle));
        assertEquals("dora", jwt.getSubject());
        assertEquals("iac-browser-user", jwt.getStringClaim("azp"));
        assertEquals(List.of(USER), jwt.getAudience());
        assertEquals("user:self", jwt.getStringClaim("scope"));
    }

    @Test
    void anIacSignInStillGrantsIacScopesAndNoServiceScopes() throws Exception {
        String handle = signIn(iac, "iac", RESOURCES, "https://platform.example.org/iac/login/callback");
        assertEquals(403, user.resolve("default", handle).status());
        var jwt = token(iac.resolve("default", handle));
        assertEquals("iac-browser", jwt.getStringClaim("azp"));
        assertEquals(List.of(IAC), jwt.getAudience());
        assertEquals("iac:read iac:write", jwt.getStringClaim("scope"));
    }

    @Test
    void theServiceApplicationKeepsTheExistingReturnPathRules() throws Exception {
        String binding = BrowserSecrets.random();
        assertEquals(400, user.start("default", "user", CONNECT + "?realm=default", binding).status());
        assertEquals(400, user.start("default", "user", "/user/login/callback", binding).status());
        assertEquals(400, user.start("default", "user", "/iac/namespaces", binding).status());
        assertEquals(403, iac.start("default", "user", CONNECT, binding).status());
    }

    private String signIn(BrowserIam app, String id, String path, String callback) throws Exception {
        String binding = BrowserSecrets.random();
        var start = app.start("default", id, path, binding);
        assertEquals(200, start.status());
        String state = start.body().get("state").asString();
        URI url = URI.create(start.body().get("authorization_url").asString());
        try (var browser = HttpClient.newHttpClient()) {
            var reply = browser.send(HttpRequest.newBuilder(url).header("Cookie", "iam-default=" + parent).build(),
                    HttpResponse.BodyHandlers.discarding());
            assertEquals(303, reply.statusCode());
            var location = URI.create(reply.headers().firstValue("Location").orElseThrow());
            assertEquals(callback, location.toString().split("[?]")[0]);
            var params = UriComponentsBuilder.fromUri(location).build().getQueryParams();
            assertEquals(state, params.getFirst("state"));
            var complete = app.complete("default", state, params.getFirst("code"), binding);
            assertEquals(200, complete.status());
            assertEquals(path, complete.body().get("path").asString());
            return complete.body().get("handle").asString();
        }
    }

    private static com.nimbusds.jwt.JWTClaimsSet token(Iam.Reply reply) throws Exception {
        assertEquals(200, reply.status());
        assertTrue(reply.body().has("access_token"));
        return SignedJWT.parse(reply.body().get("access_token").asString()).getJWTClaimsSet();
    }
}
