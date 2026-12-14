package org.chthonios.iam.realm.browser;

import com.nimbusds.jwt.SignedJWT;
import org.chthonios.core.sdk.BrowserIam;
import org.chthonios.core.sdk.Iam;
import org.chthonios.iam.conf.SwitchableSource;
import org.chthonios.iam.realm.oauth.CapturedLog;
import org.chthonios.iam.realm.user.MembershipEvidence;
import org.chthonios.iam.realm.user.ProviderAdmission;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.TestSocketUtils;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAM;
import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.chthonios.iam.realm.oauth.OAuthCalls.IAC;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "chthonios.service.iam.api.path=",
        "chthonios.service.iam.queue.realms.uri=direct:browserTest",
        "chthonios.service.iam.queue.realms.uri.sdk=direct:browserTest",
        "chthonios.service.iam.realms.default.sources=file,db,switchable",
        "chthonios.service.iam.realms.default.grants[0].user=dual",
        "chthonios.service.iam.realms.default.grants[0].audience=" + IAC,
        "chthonios.service.iam.realms.default.grants[0].scopes=iac:read,iac:write",
        "chthonios.service.iam.realms.default.interactive.remember-me=true",
        "chthonios.service.iam.applications.compute.machine-client=iac",
        "chthonios.service.iam.applications.compute.audience=" + IAC,
        "chthonios.service.iam.applications.context.machine-client=viewer",
        "chthonios.service.iam.applications.context.public-root=https://context.example.org/iac",
        "chthonios.service.iam.applications.context.audience=" + IAC,
        "chthonios.service.iam.applications.context.realms=default"
})
@ActiveProfiles({PROFILE_IN_MEMORY, "realms"})
@DirtiesContext
class ApplicationSessionsTest {

    private static final String PATH = "/iac/namespaces/dev/resources/example/?apiVersion=v1&limit=3";

    @DynamicPropertySource
    static void localIssuer(DynamicPropertyRegistry properties) throws SQLException {
        int port = TestSocketUtils.findAvailableTcpPort();
        String postgres = System.getenv("IAM_TEST_POSTGRES_PORT");
        if (postgres != null) {
            String db = "chthonios.service.iam.db.";
            String url = "jdbc:postgresql://127.0.0.1:" + Integer.parseInt(postgres) + "/postgres";
            String schema = "callback_" + UUID.randomUUID().toString().replace("-", "");
            try (var connection = DriverManager.getConnection(url, "postgres", System.getenv("IAM_TEST_POSTGRES_PASSWORD"));
                 var statement = connection.createStatement()) {
                statement.execute("create schema " + schema);
            }
            properties.add(db + "jdbc-url", () -> url + "?currentSchema=" + schema + "&options=-c%20lock_timeout%3D2000");
            properties.add(db + "driver-class-name", () -> "org.postgresql.Driver");
            properties.add(db + "username", () -> "postgres");
            properties.add(db + "password", () -> System.getenv("IAM_TEST_POSTGRES_PASSWORD"));
            properties.add(db + "flyway.locations", () -> "classpath:db/migration/iam/postgres");
        }
        properties.add("server.port", () -> port);
        properties.add("chthonios.service.iam.base-url", () -> "http://localhost:" + port);
    }

    @MockitoBean ProviderAdmission admission;
    @Autowired
    Iam bus;
    @Autowired
    SessionStore sessions;
    @Autowired
    SwitchableSource source;
    @Autowired
    @Qualifier(JDBC_TEMPLATE_IAM)
    JdbcTemplate jdbc;
    private BrowserIam compute;
    private BrowserIam context;
    private String parent;

    @BeforeEach
    void signIn() {
        compute = new BrowserIam(bus, "iac", "iac-secret");
        context = new BrowserIam(bus, "viewer", "viewer-secret");
        jdbc.update("insert into realm_grants(id,realm,kind,name,audience) values(-9,'default','user','dora',?)", IAC);
        jdbc.update("insert into realm_grant_scopes(grant_id,scope) values(-9,'iac:read'),(-9,'iac:write')");
        parent = sessions.open("default", "dora", true);
    }

    @AfterEach
    void reset() {
        source.available(true);
        source.known(true);
        jdbc.update("delete from realm_grant_scopes where grant_id=-9");
        jdbc.update("delete from realm_grants where id=-9");
        sessions.revoke("default", parent, false);
    }

    private record Tab(String state, String code, String binding) {}

    private Tab start(String path) throws Exception {
        String binding = BrowserSecrets.random();
        var start = compute.start("default", "compute", path, binding);
        assertEquals(200, start.status());
        String state = start.body().get("state").asString();
        URI url = URI.create(start.body().get("authorization_url").asString());
        assertTrue(url.toString().startsWith(start.body().get("issuer").asString() + "/oauth2/authorize?"));
        try (var browser = HttpClient.newHttpClient()) {
            var request = HttpRequest.newBuilder(url).header("Cookie", "iam-default=" + parent).build();
            var reply = browser.send(request, HttpResponse.BodyHandlers.discarding());
            assertEquals(303, reply.statusCode());
            var callback = URI.create(reply.headers().firstValue("Location").orElseThrow());
            assertEquals("https://compute.example.org/iac/login/callback", callback.toString().split("[?]")[0]);
            var params = UriComponentsBuilder.fromUri(callback).build().getQueryParams();
            assertEquals(state, params.getFirst("state"));
            assertNotNull(params.getFirst("code"));
            return new Tab(state, params.getFirst("code"), binding);
        }
    }

    private String complete(Tab tab, String path) throws Exception {
        var reply = compute.complete("default", tab.state(), tab.code(), tab.binding());
        assertEquals(200, reply.status());
        assertEquals(path, reply.body().get("path").asString());
        assertEquals(sessions.resolve("default", parent, false).orElseThrow().expiresAt().toEpochMilli(),
                reply.body().get("expires_at").asLong());
        return reply.body().get("handle").asString();
    }

    @Test
    void callbackChecksAdmissionOnceAndFirstDenialSurvivesRollback() throws Exception {
        sessions.revoke("default", parent, false);
        var evidence = new MembershipEvidence("work", BrowserSecrets.random(),
                Instant.ofEpochSecond(Instant.now().getEpochSecond() + 600));
        when(admission.resolve(evidence.version())).thenReturn(
                new MembershipEvidence.Resolved("default", "dora", evidence, Set::of));
        when(admission.recheck("default", "dora", evidence.version())).thenReturn(evidence);
        parent = sessions.open("default", "dora", true, evidence);
        var first = start(PATH);
        var second = start(PATH);
        when(admission.recheck("default", "dora", evidence.version())).thenReturn(evidence)
                .thenThrow(new ProviderAdmission.Denied());
        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            var accepted = compute.complete("default", first.state(), first.code(), first.binding());
            assertEquals(200, accepted.status());
            assertEquals(400, compute.complete("default", second.state(), second.code(), second.binding()).status());
            assertEquals(0, jdbc.queryForObject("select count(*) from browser_sessions where evidence_id=?",
                    Integer.class, evidence.version()));
            assertEquals(401, compute.resolve("default", accepted.body().get("handle").asString()).status());
        });
    }

    @Test
    void sameAudienceStillHasDistinctHandles() throws Exception {
        String handle = complete(start(PATH), PATH);
        assertEquals(BrowserSecrets.digest(handle), jdbc.queryForObject(
                "select handle_digest from browser_app_handles where handle_digest = ?", String.class,
                BrowserSecrets.digest(handle)));
        assertEquals(403, context.resolve("default", handle).status());
        var resolution = compute.resolve("default", handle);
        assertEquals(200, resolution.status());
        var jwt = SignedJWT.parse(resolution.body().get("access_token").asString()).getJWTClaimsSet();
        assertEquals("dora", jwt.getSubject());
        assertEquals("iac-browser-compute", jwt.getStringClaim("azp"));
        assertEquals(List.of(IAC), jwt.getAudience());
        assertEquals("iac:read iac:write", jwt.getStringClaim("scope"));
        assertNull(jwt.getClaim("groups"));
        assertTrue(jwt.getExpirationTime().getTime() - jwt.getIssueTime().getTime() <= 10_000);
        long deadline = Instant.now().plusSeconds(5).toEpochMilli();
        jdbc.update("update browser_sessions set expires_at=?, idle_expires=? where handle_digest=?",
                deadline, deadline, BrowserSecrets.digest(parent));
        var last = compute.resolve("default", handle);
        assertTrue(SignedJWT.parse(last.body().get("access_token").asString()).getJWTClaimsSet()
                .getExpirationTime().getTime() <= deadline);
        sessions.revoke("default", parent, false);
        assertEquals(401, compute.resolve("default", handle).status());
    }

    @Test
    void rechecksTheTargetGrantOnEveryRequest() throws Exception {
        String handle = complete(start(PATH), PATH);
        jdbc.update("delete from realm_grant_scopes where grant_id=-9 and scope='iac:write'");
        var reduced = compute.resolve("default", handle);
        assertEquals("iac:read", SignedJWT.parse(reduced.body().get("access_token").asString())
                .getJWTClaimsSet().getStringClaim("scope"));
        jdbc.update("delete from realm_grants where id=-9");
        assertEquals(403, compute.resolve("default", handle).status());
    }

    @Test
    void swappedCallbacksAndWrongMachinesDoNotConsumeEitherTab() throws Exception {
        var first = start(PATH);
        var second = start("/iac/kinds/job");
        assertEquals(403, context.complete("default", first.state(), first.code(), first.binding()).status());
        assertEquals(400, compute.complete("default", first.state(), first.code(), second.binding()).status());
        assertEquals(400, compute.complete("default", first.state(), second.code(), first.binding()).status());
        assertNotEquals(complete(second, "/iac/kinds/job"), complete(first, PATH));
        assertEquals(400, compute.complete("default", first.state(), first.code(), first.binding()).status());
    }

    @Test
    void rechecksTheDirectoryWithoutLoggingCredentials() throws Exception {
        String handle = complete(start(PATH), PATH);
        try (var log = CapturedLog.ofFailures()) {
            source.available(false);
            var unavailable = compute.resolve("default", handle);
            assertEquals(503, unavailable.status());
            assertFalse(log.all().isEmpty());
            assertFalse(log.withCauses().toString().contains(handle));
            assertFalse(unavailable.body().toString().contains(handle));
            source.available(true);
            source.known(false);
            assertEquals(403, compute.resolve("default", handle).status());
        }
    }

    @Test
    void refusesUntrustedPathsAndWrongMachine() throws Exception {
        String binding = BrowserSecrets.random();
        assertEquals(403, context.start("default", "compute", PATH, binding).status());
        for (String path : List.of("https://elsewhere", "//other", "/iac2", "/iac/../evil", "/iac//other",
                "/iac/%252fother", "/iac/login/callback", "/iac/a?redirect=https://other", "/iac/a?dryRun=true")) {
            assertEquals(400, compute.start("default", "compute", path, binding).status(), path);
        }
    }
}
