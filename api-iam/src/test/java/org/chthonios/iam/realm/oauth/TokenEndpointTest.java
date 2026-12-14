package org.chthonios.iam.realm.oauth;

import ch.qos.logback.classic.Level;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.Realms;
import org.chthonios.iam.realm.key.RealmKeys;
import org.chthonios.iam.realm.oauth.OAuthCalls.Reply;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.server.authorization.context.AuthorizationServerContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAM;
import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.chthonios.iam.realm.oauth.OAuthCalls.IAC;
import static org.chthonios.iam.realm.oauth.OAuthCalls.IAM;
import static org.chthonios.iam.realm.oauth.OAuthCalls.REFUSED;
import static org.chthonios.iam.realm.oauth.OAuthCalls.audience;
import static org.chthonios.iam.realm.oauth.OAuthCalls.basic;
import static org.chthonios.iam.realm.oauth.OAuthCalls.claims;
import static org.chthonios.iam.realm.oauth.OAuthCalls.request;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({PROFILE_IN_MEMORY, "realms"})
@DirtiesContext
class TokenEndpointTest {

    private static final String ISSUER = "http://localhost:8080/iam/realms/default";
    private static final String INTROSPECT = "/realms/default/oauth2/introspect";
    private static final String REVOKE = "/realms/default/oauth2/revoke";
    private static final String AS_IAC = basic("iac", "iac-secret");
    private static final String AS_VIEWER = basic("viewer", "viewer-secret");

    @Autowired
    private MockMvc mvc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private Realms realms;
    @Autowired
    private RealmKeys keys;
    @Autowired
    @Qualifier(JDBC_TEMPLATE_IAM)
    private JdbcTemplate jdbc;
    private OAuthCalls calls;

    @BeforeEach
    void setUp() {
        calls = new OAuthCalls(mvc, json);
    }

    private String viewerToken() throws Exception {
        return calls.token("default", "viewer", "viewer-secret").token();
    }

    @Test
    void passwordAndMachineGrantsRequireOneTargetBeforeApplyingScopes() throws Exception {
        String compute = "https://compute.example.org";
        calls.token("default", "dual", "filepass").refused(400, "invalid_target");
        calls.token("default", "dual", "filepass", "resource", IAC, "resource", compute)
                .refused(400, "invalid_target");
        assertEquals("iac:read", claims(calls.token("default", "dual", "filepass", "resource", compute,
                "resource", compute).token()).get("scope"));

        calls.token("default", "dual-reader", "viewer-secret").refused(400, "invalid_target");
        String machine = calls.token("default", "dual-reader", "viewer-secret", "resource", compute).token();
        assertEquals(List.of(compute), audience(machine));
        assertEquals(Set.of("iac:read", "iac:write"), Set.of(claims(machine).get("scope").toString().split(" ")));
    }

    @Test
    void aRegisteredClientGetsAToken() throws Exception {
        Reply reply = calls.token("default", "viewer", "viewer-secret");
        Map<String, Object> claims = claims(reply.token());

        assertEquals("client:viewer", claims.get("sub"));
        assertEquals("viewer", claims.get("azp"));
        assertEquals("iac:read", claims.get("scope"));
        assertEquals(List.of(IAC), audience(reply.token()));
        assertEquals("Bearer", reply.body().get("token_type"));
        assertEquals("iac:read", reply.body().get("scope"));
        assertFalse(reply.body().containsKey("refresh_token"));
        assertTrue(reply.header(HttpHeaders.CACHE_CONTROL).contains("no-store"));
        assertNull(AuthorizationServerContextHolder.getContext());
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 10, 1800})
    void aTokenCanBeMadeShorterButNeverLonger(int seconds) throws Exception {
        Reply reply = calls.token("default", "viewer", "viewer-secret", "token_lifetime", String.valueOf(seconds));
        Map<String, Object> claims = claims(reply.token());
        assertEquals(seconds, (long) claims.get("exp") - (long) claims.get("iat"));
        // Spring reports whole seconds remaining at the time of the reply.
        int remaining = (int) reply.body().get("expires_in");
        assertTrue(remaining >= 0 && remaining <= seconds);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "x", "1801", "", "1.5", "+1", "9223372036854775808"})
    void refusesAnInvalidLifetime(String value) throws Exception {
        invalidLifetime(calls.token("default", "viewer", "viewer-secret", "token_lifetime", value));
    }

    @Test
    void refusesTwoLifetimes() throws Exception {
        invalidLifetime(calls.token("default", "bob", "bobspassword", "token_lifetime", "10",
                "token_lifetime", "10"));
    }

    @Test
    void exchangeRefusesALifetime() throws Exception {
        invalidLifetime(calls.form("/realms/default/oauth2/token", AS_IAC, "grant_type",
                "urn:ietf:params:oauth:grant-type:token-exchange",
                "subject_token_type", "urn:chthonios:params:oauth:token-type:username", "subject_token", "bob",
                "token_lifetime", "5"));
    }

    private static void invalidLifetime(Reply reply) {
        assertEquals(400, reply.status());
        assertEquals("invalid_request", reply.body().get("error"));
    }

    @Test
    void aClientMaySendItsSecretInTheForm() throws Exception {
        Reply reply = calls.form("/realms/default/oauth2/token", null, "grant_type", "client_credentials",
                "client_id", "viewer", "client_secret", "viewer-secret");
        assertEquals("client:viewer", claims(reply.token()).get("sub"));
    }

    @Test
    void theTokenHoldsOnlyTheAgreedClaims() throws Exception {
        String token = viewerToken();
        Map<String, Object> claims = claims(token);

        assertEquals(Set.of("iss", "sub", "aud", "azp", "scope", "iat", "nbf", "exp", "jti"), claims.keySet());
        assertEquals(ISSUER, claims.get("iss"));
        assertEquals(1800L, (long) claims.get("exp") - (long) claims.get("iat"));
        assertEquals(Set.of("alg", "kid"), SignedJWT.parse(token).getHeader().toJSONObject().keySet());
        assertEquals(JWSAlgorithm.RS256, SignedJWT.parse(token).getHeader().getAlgorithm());
    }

    @Test
    void theTokenIsSignedWithTheRealmsAlgorithm() throws Exception {
        String token = calls.token("closed", "viewer", "viewer-secret").token();
        assertEquals(JWSAlgorithm.ES256, SignedJWT.parse(token).getHeader().getAlgorithm());
        Reply checked = calls.form("/realms/closed/oauth2/introspect", AS_VIEWER, "token", token);
        assertEquals(true, checked.body().get("active"));
    }

    @Test
    void theHostHeaderNeverChangesTheIssuer() throws Exception {
        Reply token = calls.send(calls.tokenRequest("default", "viewer", "viewer-secret")
                .header(HttpHeaders.HOST, "evil.example").header("X-Forwarded-Host", "evil.example"));
        assertEquals(ISSUER, claims(token.token()).get("iss"));

        Reply discovery = calls.send(get("/realms/default/.well-known/openid-configuration")
                .header(HttpHeaders.HOST, "evil.example").header("X-Forwarded-Host", "evil.example"));
        assertEquals(200, discovery.status());
        assertEquals(ISSUER, discovery.body().get("issuer"));
        List<String> urls = discovery.body().entrySet().stream()
                .filter(e -> e.getKey().endsWith("_endpoint") || e.getKey().endsWith("_uri"))
                .map(e -> (String) e.getValue()).toList();
        assertTrue(urls.size() >= 4, urls::toString);
        assertTrue(urls.stream().allMatch(url -> url.startsWith(ISSUER + "/")), urls::toString);
    }

    @Test
    void discoveryListsOnlyWhatWorks() throws Exception {
        Map<String, Object> found = calls.fetch("/realms/default/.well-known/openid-configuration").body();

        // The authorization endpoint and response types are there because OpenID Connect requires them.
        assertEquals(Set.of("issuer", "authorization_endpoint", "response_types_supported", "subject_types_supported",
                "id_token_signing_alg_values_supported", "token_endpoint", "token_endpoint_auth_methods_supported",
                "device_authorization_endpoint", "scopes_supported", "code_challenge_methods_supported",
                "jwks_uri", "grant_types_supported", "revocation_endpoint",
                "revocation_endpoint_auth_methods_supported", "introspection_endpoint",
                "introspection_endpoint_auth_methods_supported", "userinfo_endpoint"), found.keySet());
        assertEquals(ISSUER + "/userinfo", found.get("userinfo_endpoint"));
        List<String> methods = List.of("client_secret_basic", "client_secret_post");
        assertEquals(List.of("S256"), found.get("code_challenge_methods_supported"));
        assertEquals(List.of("iac:read", "iac:write", "iam:tokens", "openid"), found.get("scopes_supported"));
        assertEquals(ISSUER + "/oauth2/device_authorization", found.get("device_authorization_endpoint"));
        assertEquals(List.of("iam:tokens"), calls.fetch("/realms/closed/.well-known/openid-configuration")
                .body().get("scopes_supported"));
        assertEquals(List.of("client_secret_basic", "client_secret_post", "none"),
                found.get("token_endpoint_auth_methods_supported"));
        assertEquals(List.of("client_secret_basic", "client_secret_post", "none"),
                found.get("revocation_endpoint_auth_methods_supported"));
        assertEquals(methods, found.get("introspection_endpoint_auth_methods_supported"));
        assertEquals(List.of("client_credentials", "urn:ietf:params:oauth:grant-type:token-exchange",
                "authorization_code", "urn:ietf:params:oauth:grant-type:device_code", "refresh_token"),
                found.get("grant_types_supported"));
        assertEquals(List.of("ES256"), calls.fetch("/realms/closed/.well-known/openid-configuration").body()
                .get("id_token_signing_alg_values_supported"));
    }

    @Test
    void publishesOnlyPublicKeys() throws Exception {
        SignedJWT token = SignedJWT.parse(viewerToken());
        String published = mvc.perform(get("/realms/default/oauth2/jwks")).andReturn().getResponse()
                .getContentAsString();
        JWKSet set = JWKSet.parse(published);

        assertFalse(set.getKeys().isEmpty());
        for (JWK key : set.getKeys()) {
            Set<String> members = key.toJSONObject().keySet();
            assertTrue(List.of("d", "p", "q", "dp", "dq", "qi", "k").stream().noneMatch(members::contains),
                    members::toString);
        }
        assertTrue(token.verify(new RSASSAVerifier(set.getKeyByKeyId(token.getHeader().getKeyID()).toRSAKey())));
    }

    @Test
    void introspectsATokenByItsSignature() throws Exception {
        String token = viewerToken();
        Map<String, Object> real = claims(token);

        Map<String, Object> found = calls.form(INTROSPECT, AS_IAC, "token", token).body();
        assertEquals(true, found.get("active"));
        // The client asking is iac, whose own audience and scopes must not appear.
        assertEquals("client:viewer", found.get("sub"));
        assertEquals("viewer", found.get("client_id"));
        assertEquals("iac:read", found.get("scope"));
        assertEquals(List.of(IAC), found.get("aud"));
        assertEquals(ISSUER, found.get("iss"));
        assertEquals(((Number) real.get("iat")).longValue(), ((Number) found.get("iat")).longValue());
        assertEquals(((Number) real.get("exp")).longValue(), ((Number) found.get("exp")).longValue());

        String[] parts = token.split("\\.");
        String other = calls.token("default", "iac", "iac-secret").token().split("\\.")[1];
        Map<String, Object> inactive = Map.of("active", false);
        assertEquals(inactive, calls.form(INTROSPECT, AS_IAC, "token",
                parts[0] + "." + other + "." + parts[2]).body());
        assertEquals(inactive, calls.form(INTROSPECT, AS_IAC, "token", "junk").body());
    }

    @Test
    void introspectAllowsForASmallClockDifference() throws Exception {
        Realm realm = realms.find("default").orElseThrow();
        assertEquals(true, calls.form(INTROSPECT, AS_IAC, "token", signed(realm, Instant.now().plusSeconds(3)))
                .body().get("active"));
        assertEquals(Map.of("active", false), calls.form(INTROSPECT, AS_IAC, "token",
                signed(realm, Instant.now().minusSeconds(3600))).body());
    }

    private String signed(Realm realm, Instant from) throws Exception {
        JWK key = keys.signingKey(realm);
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(),
                new JWTClaimsSet.Builder().issuer(realm.issuer()).subject("bob").claim("azp", "bob").audience(IAC)
                        .issueTime(Date.from(from)).notBeforeTime(Date.from(from))
                        .expirationTime(Date.from(from.plusSeconds(60))).build());
        jwt.sign(new RSASSASigner(key.toRSAKey()));
        return jwt.serialize();
    }

    @Test
    void introspectNeedsARegisteredClient() throws Exception {
        String token = viewerToken();
        calls.form(INTROSPECT, null, "token", token).refused(401, "invalid_client");
        calls.form(INTROSPECT, basic("svc-file", "50%+off"), "token", token).refused(401, "invalid_client");
        calls.form(INTROSPECT, basic("svc-file", "50%25%2Boff"), "token", token).refused(401, "invalid_client");
        calls.form(INTROSPECT, basic("svc-file", "50%+off"), "token", token, "grant_type", "client_credentials")
                .refused(401, "invalid_client");
        calls.form(REVOKE, basic("svc-file", "50%+off"), "token", token, "grant_type", "client_credentials")
                .refused(401, "invalid_client");
    }

    @Test
    void aBearerTokenDoesNotSignAClientIn() throws Exception {
        String token = viewerToken();
        for (String path : List.of(INTROSPECT, REVOKE, "/realms/default/oauth2/token")) {
            calls.form(path, "Bearer " + token, "token", token, "grant_type", "client_credentials")
                    .refused(401, "invalid_token");
            calls.form(path, "Bearer " + token, "token", token, "grant_type", "client_credentials",
                    "client_id", "viewer", "client_secret", "viewer-secret").refused(401, "invalid_token");
        }
    }

    @Test
    void refusesToRevokeAnAccessToken() throws Exception {
        String token = viewerToken();
        calls.form(REVOKE, AS_VIEWER, "token", token).refused(400, "unsupported_token_type");
        calls.form(REVOKE, AS_IAC, "token", token).refused(400, "unsupported_token_type");
        // An unknown token needs no revoking, which RFC 7009 reports as success.
        assertEquals(200, calls.form(REVOKE, AS_VIEWER, "token", "junk").status());
    }

    @Test
    void aTokenFromOneRealmIsInactiveInAnother() throws Exception {
        String partners = calls.token("partners", "bob", "partnerpass").token();
        assertEquals(Map.of("active", false), calls.form(INTROSPECT, AS_IAC, "token", partners).body());
    }

    @Test
    void theOldEndpointsRefuseARealmToken() throws Exception {
        String token = viewerToken();
        for (String path : List.of("/auth/verify", "/auth/details")) {
            int status = mvc.perform(get(path).header("x-chth-iam-token", token).accept("application/json"))
                    .andReturn().getResponse().getStatus();
            assertEquals(404, status, path);
            status = mvc.perform(get(path).header("authorization", "Bearer " + token).accept("application/json"))
                    .andReturn().getResponse().getStatus();
            assertEquals(404, status, path);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"/realms/nope/oauth2/token", "/realms/default/other",
            "/realms", "/realms/default", "/realms/DEFAULT/oauth2/token", "/realms/default/oauth2/token/",
            "/realms/default/partners/oauth2/token", "/realms/default/oauth2/par",
            "/realms/default/oauth2/device_verification",
            "/realms/default/oauth2/register", "/realms/default/connect/register", "/realms/default/connect/logout",
            "/realms/default/userinfo/bob", "/realms/default/groups/bob",
            "/realms/default/.well-known/oauth-authorization-server",
            "/realms/default/.well-known/oauth-protected-resource",
            "/realms/default/.well-known/openid-configuration/x"})
    void anythingElseIsNotFound(String path) throws Exception {
        for (var request : List.of(get(path), post(path).param("grant_type", "client_credentials"),
                request(path, AS_VIEWER, "grant_type", "client_credentials"))) {
            Reply reply = calls.send(request).refused(404, "not_found");
            assertNull(reply.header(HttpHeaders.WWW_AUTHENTICATE));
            assertNull(reply.header(HttpHeaders.LOCATION));
        }
    }

    @Test
    void anEndpointAnswersOnlyItsOwnMethod() throws Exception {
        calls.fetch("/realms/default/oauth2/token").refused(404, "not_found");
        for (String path : List.of("/realms/default/oauth2/jwks", "/realms/default/groups",
                "/realms/default/userinfo")) {
            calls.send(post(path)).refused(404, "not_found");
        }
    }

    @ParameterizedTest
    @CsvSource({"authorization_code,code,x", "refresh_token,refresh_token,x", "password,username,bob",
            "urn:ietf:params:oauth:grant-type:device_code,device_code,x",
            "urn:ietf:params:oauth:grant-type:jwt-bearer,assertion,x"})
    void noOtherGrantWorks(String grant, String field, String value) throws Exception {
        calls.form("/realms/default/oauth2/token", AS_IAC, "grant_type", grant, field, value)
                .refused(400, "unsupported_grant_type");
        calls.form("/realms/default/oauth2/token", basic("svc-file", "50%+off"), "grant_type", grant, field, value)
                .refused(401, "invalid_client");
    }

    @Test
    void theGrantTypeMustBeSentOnce() throws Exception {
        calls.form("/realms/default/oauth2/token", AS_IAC).refused(400, "invalid_request");
        calls.form("/realms/default/oauth2/token", AS_IAC, "grant_type", "client_credentials",
                "grant_type", "client_credentials").refused(400, "invalid_request");
    }

    @Test
    void noCredentialsAreRefusedWithoutAPrompt() throws Exception {
        Reply reply = calls.form("/realms/default/oauth2/token", null, "grant_type", "client_credentials",
                "client_id", "viewer").refused(401, "invalid_client");
        assertEquals(REFUSED, reply.body().get("error_description"));
        assertNull(reply.header(HttpHeaders.WWW_AUTHENTICATE));
    }

    @Test
    void aWrongSecretInABasicHeaderNamesTheRealm() throws Exception {
        Reply basic = calls.token("partners", "viewer", "wrong").refused(401, "invalid_client");
        assertEquals("Basic realm=\"partners\"", basic.header(HttpHeaders.WWW_AUTHENTICATE));
        Reply form = calls.form("/realms/default/oauth2/token", null, "grant_type", "client_credentials",
                "client_id", "viewer", "client_secret", "wrong").refused(401, "invalid_client");
        assertNull(form.header(HttpHeaders.WWW_AUTHENTICATE));
        assertEquals("Basic realm=\"default\"", calls.form(INTROSPECT, basic("viewer", "50%+off"), "token", "x")
                .refused(401, "invalid_client").header(HttpHeaders.WWW_AUTHENTICATE));
    }

    @Test
    void aDPoPHeaderIsIgnored() throws Exception {
        Reply reply = calls.send(calls.tokenRequest("default", "viewer", "viewer-secret")
                .header("DPoP", "not-a-proof"));
        assertEquals("Bearer", reply.body().get("token_type"));
        assertFalse(claims(reply.token()).containsKey("cnf"));
    }

    @Test
    void aClientMayAskForLessButNotForMore() throws Exception {
        String token = calls.token("default", "iac", "iac-secret", "resource", IAM, "resource", IAC,
                "scope", "iam:groups iam:admin").token();
        assertEquals(List.of(IAM), audience(token));
        assertEquals("iam:groups", claims(token).get("scope"));
        calls.token("default", "iac", "iac-secret", "resource", IAC).refused(400, "invalid_target");
        calls.token("default", "iac", "iac-secret", "scope", "iam:admin").refused(400, "invalid_scope");
    }

    @Test
    void aClientInTheDatabaseNeedsARealHashAndNeverReplacesOneInTheFile() throws Exception {
        String hash = "{bcrypt}" + new BCryptPasswordEncoder(4).encode("a+b%zz");
        register("plain", "{noop}plain-secret");
        register("stored", hash);
        register("viewer", hash);

        calls.token("default", "plain", "plain-secret").refused(401, "invalid_client");
        assertEquals("client:stored", claims(calls.token("default", "stored", "a+b%zz").token()).get("sub"));
        assertEquals("client:stored", claims(calls.token("default", "stored", "a%2Bb%25zz").token()).get("sub"));
        calls.token("default", "viewer", "a+b%zz").refused(401, "invalid_client");
        assertEquals(hash, jdbc.queryForObject("select secret_hash from realm_clients where client_id = 'stored'",
                String.class));
    }

    private void register(String id, String hash) {
        jdbc.update("insert into realm_clients (realm, client_id, secret_hash) values ('default', ?, ?)", id, hash);
        jdbc.update("insert into realm_client_access (realm, client_id, kind, name) values ('default', ?, 'audience', ?)",
                id, IAC);
    }

    @Test
    void aDatabaseThatCannotAnswerIsA503() throws Exception {
        String unknownKey = calls.token("partners", "bob", "partnerpass").token();
        jdbc.execute("alter table realm_clients rename to realm_clients_away");
        jdbc.execute("alter table realm_keys rename to realm_keys_away");
        try (CapturedLog log = new CapturedLog(OutageLog.class)) {
            for (Reply reply : List.of(
                    calls.token("default", "someone", "wrong"),
                    calls.form(INTROSPECT, basic("someone", "wrong"), "token", "x"),
                    // No test asks the services realm for a key, so it has none in memory.
                    calls.fetch("/realms/services/oauth2/jwks"),
                    calls.token("services", "viewer", "viewer-secret"),
                    calls.form("/realms/services/oauth2/introspect", AS_VIEWER, "token", unknownKey),
                    calls.form("/realms/services/oauth2/revoke", AS_VIEWER, "token", unknownKey))) {
                reply.refused(503, "temporarily_unavailable");
                assertFalse(reply.body().toString().contains("realm"), reply.body()::toString);
            }
            // Six refusals, but only one cause in each of the two realms.
            assertEquals(2, log.at(Level.WARN).size(), () -> log.at(Level.WARN).toString());
            assertTrue(log.at(Level.WARN).getFirst().contains("'default'"));
            assertTrue(log.at(Level.WARN).getFirst().contains("JdbcSQLSyntaxErrorException"));
            assertTrue(log.at(Level.WARN).getFirst().contains("Table \"REALM_CLIENTS\" not found"));
        } finally {
            jdbc.execute("alter table realm_clients_away rename to realm_clients");
            jdbc.execute("alter table realm_keys_away rename to realm_keys");
        }
        assertNotEquals(503, calls.token("default", "someone", "wrong").status());
    }
}
