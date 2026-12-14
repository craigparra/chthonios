package org.chthonios.iam.realm.oauth;

import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.RealmContext;
import org.chthonios.iam.realm.RealmProperties;
import org.chthonios.iam.realm.Realms;
import com.github.benmanes.caffeine.cache.Ticker;
import org.chthonios.iam.realm.access.AccessService;
import org.chthonios.iam.realm.access.TargetPolicy;
import org.chthonios.iam.realm.user.GroupService;
import org.chthonios.iam.realm.user.ProviderAdmission;
import org.chthonios.iam.realm.user.MembershipEvidence;
import org.chthonios.iam.realm.browser.BrowserSecrets;
import org.chthonios.iam.realm.browser.SessionStore;
import org.chthonios.iam.realm.oauth.CodeGrant.ApprovedGrant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.server.authorization.context.AuthorizationServerContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAM;
import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.chthonios.iam.realm.oauth.OAuthCalls.claims;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

@SpringBootTest(properties = {
        "chthonios.service.iam.realms.default.interactive.clients[0].id=reader",
        "chthonios.service.iam.realms.default.interactive.clients[0].grants=authorization_code,refresh_token",
        "chthonios.service.iam.realms.default.interactive.clients[0].redirect-uris=https://reader.test/login",
        "chthonios.service.iam.realms.default.interactive.clients[0].resources=https://compute.example.org",
        "chthonios.service.iam.realms.default.interactive.clients[0].scopes=iac:read",
        "chthonios.service.iam.realms.default.interactive.cli-normal.idle=20m",
        "chthonios.service.iam.realms.default.interactive.cli-normal.maximum=30m"
})
@AutoConfigureMockMvc
@ActiveProfiles({PROFILE_IN_MEMORY, "realms"})
@DirtiesContext
class RefreshGrantTest {

    private static final String CLI = "chth-cli";
    private static final String RESOURCE = "https://compute.example.org";
    private static final String TOKEN = "/realms/default/oauth2/token";
    private static final Instant NOW = Instant.parse("2030-01-01T01:00:00Z");
    @Autowired @Qualifier(JDBC_TEMPLATE_IAM) JdbcTemplate jdbc;
    @Autowired Realms realms;
    @Autowired RealmProperties properties;
    @Autowired BrowserSecrets secrets;
    @Autowired InteractiveClients clients;
    @Autowired AccessService access;
    @Autowired ConsentStore consent;
    @Autowired RefreshFamilies families;
    @MockitoSpyBean InteractiveTokens signer;
    @Autowired SessionStore sessions;
    @Autowired CodeGrant codes;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    private OAuthCalls calls;
    private String cookie;
    private ApprovedGrant grant;

    @BeforeEach
    void prepare() {
        calls = new OAuthCalls(mvc, json);
        cookie = sessions.open("default", "dual", false);
        grant = new ApprovedGrant("default", "dual", CLI, RESOURCE, Set.of("iac:read", "iac:write"),
                sessions.resolve("default", cookie, false).orElseThrow().id(), Instant.now());
    }

    @AfterEach
    void clean() {
        sessions.revoke("default", cookie, false);
        jdbc.update("delete from refresh_families");
    }

    private RefreshFamilies replica(int minutes, Realms registry) {
        return new RefreshFamilies(jdbc, Clock.fixed(NOW.plusSeconds(minutes * 60L), ZoneOffset.UTC),
                properties, secrets, registry, clients, access, consent,
                (realm, subject, id) -> new MembershipEvidence("entra", id, NOW.plusSeconds(120)));
    }

    private RefreshFamilies.Rotation rotate(String token) {
        return families.rotate("default", CLI, token);
    }

    private String errorOnRefresh(String token) {
        return assertThrows(OAuth2AuthenticationException.class, () -> rotate(token)).getError().getErrorCode();
    }

    @Test
    void rotationOnAnotherReplicaPreservesEvidenceAndItsDeadline(@Autowired TargetPolicy targets) {
        var evidence = new MembershipEvidence("entra", "version-a", NOW.plusSeconds(120));
        var external = new ApprovedGrant("default", "dual", CLI, RESOURCE, grant.scopes(), grant.sessionId(),
                NOW, evidence.version(), evidence.validUntil());
        var token = replica(0, realms).start(external, false);
        var clock = Clock.fixed(NOW.plusSeconds(60), ZoneOffset.UTC);
        var groups = new GroupService(Duration.ofMinutes(5), 100, Ticker.systemTicker(), clock,
                id -> new MembershipEvidence.Resolved("default", "dual", evidence, Set::of));
        var other = new RefreshFamilies(jdbc, clock, properties, secrets, realms, clients,
                new AccessService(groups, targets), consent, (realm, subject, id) -> evidence);
        var rotated = other.rotate("default", CLI, token);
        assertEquals("version-a", rotated.grant().evidenceId());
        assertEquals(evidence.validUntil(), rotated.grant().evidenceExpiresAt());
        assertThrows(OAuth2AuthenticationException.class, () -> replica(2, realms)
                .rotate("default", CLI, rotated.token()));
    }

    @Test
    void lostMembershipRevokesFamilyEvenIfReadmittedLater() {
        var approved = new ApprovedGrant("default", "dual", CLI, RESOURCE, grant.scopes(), grant.sessionId(),
                NOW, "version-a", NOW.plusSeconds(120));
        String token = replica(0, realms).start(approved, false);
        var denied = new RefreshFamilies(jdbc, Clock.fixed(NOW, ZoneOffset.UTC), properties,
                secrets, realms, clients, access, consent, (realm, subject, id) -> {
                    throw new ProviderAdmission.Denied();
                });
        assertThrows(OAuth2AuthenticationException.class, () -> denied.rotate("default", CLI, token));
        assertThrows(OAuth2AuthenticationException.class, () -> replica(0, realms).rotate("default", CLI, token));
    }

    @Test
    void missingEvidenceCannotBorrowALocalAccount() {
        var external = new ApprovedGrant("default", "dual", CLI, RESOURCE, grant.scopes(), grant.sessionId(),
                Instant.now(), "missing", Instant.now().plusSeconds(300));
        assertThrows(OAuth2AuthenticationException.class, () -> families.start(external, false));
    }

    @Test
    void signingFailureLeavesTheCurrentCredentialUsable() throws Exception {
        String first = families.start(grant, false);
        doThrow(org.chthonios.iam.realm.web.OAuthErrors.refused("invalid_token"))
                .doCallRealMethod().when(signer).issue(any(), any());
        calls.form(TOKEN, null, "grant_type", "refresh_token", "client_id", CLI, "refresh_token", first)
                .refused(401, "invalid_token");
        var retry = calls.form(TOKEN, null, "grant_type", "refresh_token", "client_id", CLI, "refresh_token", first);
        assertEquals(200, retry.status());
        String next = (String) retry.body().get("refresh_token");
        assertFalse(next.isBlank());
        assertNotEquals(first, next);
        assertEquals("dual", rotate(next).grant().subject());
    }

    @Test
    void replayRevokesTheEntireFamily() {
        String first = families.start(grant, false);
        String other = families.start(grant, false);
        var next = rotate(first);
        assertNotEquals(first, next.token());
        var last = rotate(next.token());
        assertEquals("invalid_grant", errorOnRefresh(first));
        assertEquals("invalid_grant", errorOnRefresh(next.token()));
        assertEquals("invalid_grant", errorOnRefresh(last.token()));
        assertEquals(Set.of("iac:read"), rotate(other).grant().scopes());
    }

    @Test
    void concurrentReplayCommitsRevocationAcrossReplicas() throws Exception {
        String first = replica(0, realms).start(grant, false);
        Callable<String> refresh = () -> {
            try {
                return replica(1, realms).rotate("default", CLI, first).token();
            } catch (OAuth2AuthenticationException e) {
                assertEquals("invalid_grant", e.getError().getErrorCode());
                return null;
            }
        };
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var results = pool.invokeAll(List.of(refresh, refresh));
            var a = results.getFirst().get();
            var b = results.getLast().get();
            assertNotEquals(a == null, b == null);
            assertThrows(OAuth2AuthenticationException.class,
                    () -> replica(2, realms).rotate("default", CLI, a == null ? b : a));
        }
    }

    @Test
    void exactIdleAndAbsoluteExpiryAndCleanup() {
        var original = replica(0, realms);
        String idle = original.start(grant, true);
        String active = original.start(grant, false);
        var next = replica(19, realms).rotate("default", CLI, active);
        assertThrows(OAuth2AuthenticationException.class, () -> replica(20, realms).rotate("default", CLI, idle));
        assertThrows(OAuth2AuthenticationException.class, () -> replica(30, realms).rotate("default", CLI, next.token()));
        replica(30, realms).cleanup();
        assertEquals(0, jdbc.queryForObject("select count(*) from refresh_tokens", Integer.class));
    }

    @Test
    void wrongRealmClientAndChangedIssuerCannotRotateOrRevoke() {
        String first = replica(0, realms).start(grant, false);
        var old = realms.find("default").orElseThrow();
        var changed = new Realm(old.name(), "https://another.example.org", old.algorithm(), old.passwordForToken(),
                old.users(), old.stores());
        var other = replica(0, new Realms(List.of(changed)));
        other.revoke("default", CLI, first);
        assertThrows(OAuth2AuthenticationException.class, () -> other.rotate("default", CLI, first));
        families.revoke("partners", CLI, first);
        families.revoke("default", "reader", first);
        assertThrows(OAuth2AuthenticationException.class, () -> families.rotate("partners", CLI, first));
        assertThrows(OAuth2AuthenticationException.class, () -> families.rotate("default", "reader", first));
        assertEquals(RESOURCE, replica(1, realms).rotate("default", CLI, first).grant().resource());
    }

    @Test
    void independentCliSurvivesLogoutAndRevokesOnlyItsOwnFamily() throws Exception {
        String first = families.start(grant, false);
        String other = families.start(grant, false);
        assertEquals(1, sessions.revoke("default", cookie, false));
        calls.form(TOKEN, null, "grant_type", "refresh_token", "client_id", CLI,
                "refresh_token", first, "resource", OAuthCalls.IAM).refused(400, "invalid_target");
        calls.form(TOKEN, null, "grant_type", "refresh_token", "client_id", CLI,
                "refresh_token", first, "scope", "iac:write").refused(400, "invalid_scope");
        var response = calls.form(TOKEN, null, "grant_type", "refresh_token", "client_id", CLI,
                "refresh_token", first, "resource", RESOURCE);
        assertEquals("iac:read", claims(response.token()).get("scope"));
        assertEquals("refresh_token", claims(response.token()).get("grant_type"));
        assertEquals(List.of(RESOURCE), OAuthCalls.audience(response.token()));
        var introspection = calls.form("/realms/default/oauth2/introspect", OAuthCalls.basic("iac", "iac-secret"),
                "token", response.token());
        assertEquals("refresh_token", introspection.body().get("grant_type"));
        String next = (String) response.body().get("refresh_token");
        assertEquals(200, calls.form("/realms/default/oauth2/revoke", null, "client_id", CLI,
                "token", next, "token_type_hint", "refresh_token").status());
        assertEquals("invalid_grant", errorOnRefresh(next));
        assertEquals("dual", rotate(other).grant().subject());
    }

    @Test
    void eligibleCodeReceivesRefreshAndLosesItWhenConsentIsWithdrawn() throws Exception {
        String verifier = BrowserSecrets.random();
        String redirect = "https://reader.test/login";
        var request = new CodeGrant.Request("reader", redirect, RESOURCE, Set.of("iac:read"),
                BrowserSecrets.digest(verifier), null, "state");
        String code;
        AuthorizationServerContextHolder.setContext(new RealmContext(realms.find("default").orElseThrow(), null));
        try {
            code = codes.issue(request, sessions.resolve("default", cookie, false).orElseThrow(), true);
        } finally {
            AuthorizationServerContextHolder.resetContext();
        }
        var response = calls.form(TOKEN, null, "grant_type", "authorization_code", "client_id", "reader",
                "redirect_uri", redirect, "code_verifier", verifier, "code", code);
        assertEquals(200, response.status());
        String first = (String) response.body().get("refresh_token");
        var next = families.rotate("default", "reader", first);
        jdbc.update("delete from browser_consents");
        assertThrows(OAuth2AuthenticationException.class, () -> families.rotate("default", "reader", next.token()));
    }
}
