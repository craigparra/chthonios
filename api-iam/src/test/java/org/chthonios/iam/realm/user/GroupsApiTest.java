package org.chthonios.iam.realm.user;

import ch.qos.logback.classic.Level;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.chthonios.iam.conf.SwitchableSource;
import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.RealmContext;
import org.chthonios.iam.realm.Realms;
import org.chthonios.iam.realm.key.RealmKeys;
import org.chthonios.iam.realm.oauth.CapturedLog;
import org.chthonios.iam.realm.oauth.CodeGrant.ApprovedGrant;
import org.chthonios.iam.realm.oauth.InteractiveTokens;
import org.chthonios.iam.realm.oauth.OAuthCalls;
import org.chthonios.iam.realm.oauth.OAuthCalls.Reply;
import org.chthonios.iam.realm.web.Caller;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.authorization.context.AuthorizationServerContextHolder;
import org.springframework.security.oauth2.server.authorization.settings.AuthorizationServerSettings;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.util.MultiValueMap;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.chthonios.iam.realm.oauth.OAuthCalls.IAC;
import static org.chthonios.iam.realm.oauth.OAuthCalls.IAM;
import static org.chthonios.iam.realm.oauth.OAuthCalls.basic;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({PROFILE_IN_MEMORY, "realms"})
@DirtiesContext
class GroupsApiTest {

    private static final String GROUPS = "/realms/default/groups";
    private static final String USER_INFO = "/realms/default/userinfo";
    private static final List<String> BOBS = List.of("DG-Admins", "DG-Developers", "DG-Users", "file-admins");
    private static final List<String> BENS = List.of("DG-Developers", "DG-Editors", "DG-Managers", "DG-Submanagers",
            "DG-Users");

    @Autowired
    private MockMvc mvc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private Realms realms;
    @Autowired
    private RealmKeys keys;
    @Autowired
    private GroupsApi api;
    @Autowired
    private SwitchableSource switchable;
    private OAuthCalls calls;

    @BeforeEach
    void setUp() {
        calls = new OAuthCalls(mvc, json);
    }

    @AfterEach
    void restore() {
        switchable.available(true);
        switchable.fault(null);
        SecurityContextHolder.clearContext();
        AuthorizationServerContextHolder.resetContext();
    }

    private String bob(String... fields) throws Exception {
        return calls.token("default", "bob", "bobspassword", fields).token();
    }

    private String iac() throws Exception {
        return calls.token("default", "iac", "iac-secret").token();
    }

    private String signed(String subject, String audience, String scope, Instant from) throws Exception {
        Realm realm = realms.find("default").orElseThrow();
        JWK key = keys.signingKey(realm);
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(),
                new JWTClaimsSet.Builder().issuer(realm.issuer()).subject(subject).claim("azp", subject)
                        .audience(audience).claim("scope", scope).issueTime(Date.from(from))
                        .expirationTime(Date.from(from.plusSeconds(60))).build());
        jwt.sign(new RSASSASigner(key.toRSAKey()));
        return jwt.serialize();
    }

    private static Map<String, Object> answer(String subject, List<String> groups) {
        return Map.of("subject", subject, "groups", groups);
    }

    @Test
    void aSignedReferenceNeverFallsBackToTheLinkedUsersLocalGroups(@Autowired InteractiveTokens tokens) throws Exception {
        var deadline = Instant.now().plusSeconds(100);
        var grant = new ApprovedGrant("default", "bob", "reader", IAC, Set.of("iac:read"), "session",
                Instant.now(), "version-a", deadline);
        var token = tokens.issue(grant).getTokenValue();
        var claims = OAuthCalls.claims(token);
        assertEquals("version-a", claims.get("evidence_id"));
        assertEquals(deadline.getEpochSecond(), claims.get("evidence_exp"));
        assertEquals(deadline.getEpochSecond(), claims.get("exp"));
        assertFalse(claims.containsKey("groups"));
        assertEquals(503, calls.asBearer(GROUPS, token).status());
    }

    @Test
    void noCallerCanSubstituteEvidenceAndNoServiceCanFallBackToLocalGroups() throws Exception {
        var response = calls.send(get(GROUPS).header(HttpHeaders.AUTHORIZATION, "Bearer " + bob())
                .header("evidence_id", "other").header("evidence_exp", "1"));
        assertEquals(answer("bob", BOBS), response.body());
        calls.asBearer(GROUPS + "?evidence_id=other", bob()).refused(400, "invalid_request");
        calls.asBearer(GROUPS + "?subject=ben&evidence_id=a&evidence_id=b", iac()).refused(400, "invalid_request");
        assertEquals(503, calls.asBearer(GROUPS + "?subject=ben&evidence_id=missing", iac()).status());
    }

    @Test
    void aUserSeesTheirOwnGroupsWhateverTheTokensAudience() throws Exception {
        for (String audience : List.of(IAC, IAM)) {
            String token = bob("resource", audience);
            for (String path : List.of(GROUPS, GROUPS + "?subject=bob", GROUPS + "?subject=BoB")) {
                Reply reply = calls.asBearer(path, token);
                assertEquals(200, reply.status());
                assertEquals(answer("bob", BOBS), reply.body());
                assertTrue(reply.header(HttpHeaders.CACHE_CONTROL).contains("no-store"));
            }
        }
    }

    @Test
    void aUserCannotSeeSomeoneElses() throws Exception {
        Instant now = Instant.now();
        for (String token : List.of(bob(), calls.token("default", "viewer", "viewer-secret").token(),
                signed("bob", IAC, "iam:groups", now), signed("bob", IAM, "iam:tokens iam:groupsx", now),
                signed("bob", IAM, null, now))) {
            for (String other : List.of("ben", "nobody", "client:iac", "")) {
                Reply reply = calls.asBearer(GROUPS + "?subject=" + other, token);
                reply.refused(403, "insufficient_scope");
            }
        }
    }

    @Test
    void aServiceWithTheScopeCanLookUpAUser() throws Exception {
        assertEquals(answer("ben", BENS), calls.asBearer(GROUPS + "?subject=BEN", iac()).body());
    }

    @ParameterizedTest
    @ValueSource(strings = {"nobody", "client:viewer", "client:nobody", "", " ben", "ben ", "b\u0000n", "bob,ben"})
    void anUnknownSubjectIsNotFound(String subject) throws Exception {
        calls.send(get(GROUPS).queryParam("subject", subject).header(HttpHeaders.AUTHORIZATION, "Bearer " + iac()))
                .refused(404, "user_not_found");
    }

    @Test
    void onlyOneSubjectMayBeNamed() throws Exception {
        calls.asBearer(GROUPS + "?subject=bob&subject=ben", iac()).refused(400, "invalid_request");
    }

    @Test
    void aClientHasNoGroupsOfItsOwn() throws Exception {
        for (String path : List.of(GROUPS, GROUPS + "?subject=client:iac", GROUPS + "?subject=CLIENT:IAC")) {
            assertEquals(answer("client:iac", List.of()), calls.asBearer(path, iac()).body());
        }
    }

    @Test
    void aLimitCutsTheCallersOwnGroupsOnly() {
        assertEquals(BOBS, groupsFor(null, null));
        assertEquals(List.of(), groupsFor(Set.of(), null));
        assertEquals(List.of("DG-Users"), groupsFor(Set.of("DG-Users", "DG-Managers"), "BOB"));
        assertEquals(List.of("DG-Developers", "DG-Users"), groupsFor(Set.of("DG-DEVELOPERS", "dg-users"), null));
        assertEquals(BENS, groupsFor(Set.of("DG-Users"), "ben"));
    }

    @Test
    void onlyTheServiceGetsTheFullMembershipOfTheVerifiedSource() {
        Realm realm = realms.find("default").orElseThrow();
        AuthorizationServerContextHolder.setContext(
                new RealmContext(realm, AuthorizationServerSettings.builder().build()));
        var deadline = Instant.now().plusSeconds(120);
        var evidence = new MembershipEvidence("entra", "version-a", deadline);
        var source = new GroupService(Duration.ofMinutes(5), 100, System::nanoTime, Clock.systemUTC(),
                id -> new MembershipEvidence.Resolved("default", "alice", evidence, () -> Set.of("Staff", "Billing")));
        var endpoint = new GroupsApi(source, IAM);
        var service = new Caller(realm, "client:iac", true, Set.of(IAM), Set.of("iam:groups"), null, null, null);
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(service, null));
        var reply = endpoint.groups(MultiValueMap.fromSingleValue(Map.of("subject", "ALICE", "evidence_id", "version-a")));
        assertEquals(List.of("Billing", "Staff"), reply.groups());
        assertEquals("version-a", reply.evidenceId());
        var owner = new Caller(realm, "alice", false, Set.of(IAC), Set.of(), Set.of("billing"), null, null,
                "version-a", deadline);
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(owner, null));
        assertEquals(List.of("Billing"), endpoint.groups(MultiValueMap.fromSingleValue(Map.of())).groups());
    }

    private List<String> groupsFor(Set<String> limit, String subject) {
        Realm realm = realms.find("default").orElseThrow();
        AuthorizationServerContextHolder.setContext(
                new RealmContext(realm, AuthorizationServerSettings.builder().build()));
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(
                new Caller(realm, "bob", false, Set.of(IAM), Set.of("iam:groups"), limit, null, null),
                null));
        return List.copyOf(api.groups(subject == null ? MultiValueMap.fromSingleValue(Map.of())
                : MultiValueMap.fromSingleValue(Map.of("subject", subject))).groups());
    }

    @Test
    void groupsAreNeverInAHeaderOrAToken() throws Exception {
        String token = bob();
        Reply reply = calls.asBearer(GROUPS, token);
        for (String name : reply.result().getResponse().getHeaderNames()) {
            assertFalse(reply.result().getResponse().getHeaders(name).toString().contains("DG-"), name);
        }
        assertFalse(OAuthCalls.claims(token).toString().contains("DG-"));
    }

    @Test
    void userInfoDescribesTheUser() throws Exception {
        Reply reply = calls.asBearer(USER_INFO, bob("resource", IAC));
        assertEquals(200, reply.status());
        // The directory holds no email for bob.
        assertEquals(Map.of("sub", "bob", "preferred_username", "bob", "name", "Bob Hamilton"), reply.body());
        assertTrue(reply.header(HttpHeaders.CACHE_CONTROL).contains("no-store"));

        String dora = calls.token("flaky", "dora", "dorapass").token();
        assertEquals(Map.of("sub", "dora", "preferred_username", "dora", "name", "Dora", "email", "dora@example.org"),
                calls.asBearer("/realms/flaky/userinfo", dora).body());
        assertEquals(Map.of("sub", "client:iac"), calls.asBearer(USER_INFO, iac()).body());
    }

    @Test
    void aUserWhoHasGoneIsNotDescribed() throws Exception {
        String token = signed("leaver", IAM, "iam:tokens", Instant.now());
        Reply reply = calls.asBearer(USER_INFO, token).refused(401, "invalid_token");
        assertEquals(List.of("Bearer"), reply.result().getResponse().getHeaders(HttpHeaders.WWW_AUTHENTICATE));
        calls.asBearer(GROUPS, token).refused(404, "user_not_found");
    }

    @Test
    void anUnavailableDirectoryIsA503() throws Exception {
        String dora = calls.token("flaky", "dora", "dorapass").token();
        switchable.available(false);
        try (CapturedLog log = CapturedLog.ofFailures()) {
            calls.asBearer("/realms/flaky/groups", dora).refused(503, "temporarily_unavailable");
            calls.asBearer("/realms/flaky/userinfo", dora).refused(503, "temporarily_unavailable");
            assertEquals(2, log.at(Level.DEBUG).size());
        }
    }

    @Test
    void anUnexpectedFaultIsA500ThatSaysNothingAboutIt() throws Exception {
        String dora = calls.token("flaky", "dora", "dorapass").token();
        switchable.fault(new IllegalStateException("inner workings"));
        try (CapturedLog log = CapturedLog.ofFailures()) {
            for (String path : List.of("/realms/flaky/groups", "/realms/flaky/userinfo")) {
                Reply reply = calls.asBearer(path, dora).refused(500, "server_error");
                assertFalse(reply.body().toString().contains("inner workings"));
            }
            assertEquals(2, log.at(Level.ERROR).size());
            assertTrue(log.at(Level.ERROR).getFirst().contains("inner workings"));
            assertFalse(log.all().toString().contains(dora));
        }
    }

    @Test
    void aRequestTheServerCannotReadIsNotAFaultInIam() throws Exception {
        try (CapturedLog log = CapturedLog.ofFailures()) {
            for (String path : List.of(GROUPS, USER_INFO)) {
                calls.send(get(path).queryParam("a\u0000b", "c").header(HttpHeaders.AUTHORIZATION, "Bearer " + bob()))
                        .refused(400, "invalid_request");
                calls.asBearer(path, "a\u0000b").refused(400, "invalid_request");
            }
            assertEquals(List.of(), log.all());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {GROUPS, USER_INFO})
    void aMissingOrBadTokenIsChallenged(String path) throws Exception {
        String good = bob();
        String elsewhere = calls.token("partners", "bob", "partnerpass").token();
        for (Reply reply : List.of(
                calls.fetch(path),
                calls.asBearer(path, "junk"),
                calls.asBearer(path, "two words"),
                calls.asBearer(path, ""),
                calls.asBearer(path, elsewhere),
                calls.asBearer(path, signed("bob", IAM, "", Instant.now().minusSeconds(3600))),
                calls.fetch(path + "?access_token=" + good),
                calls.send(get(path).param("access_token", good)
                        .contentType("application/x-www-form-urlencoded")),
                calls.send(get(path).header(HttpHeaders.AUTHORIZATION, basic("bob", "bobspassword"))),
                calls.send(get(path).header(HttpHeaders.AUTHORIZATION, "DPoP " + good).header("DPoP", "x")),
                calls.send(get(path).accept("text/html")))) {
            reply.refused(401, "invalid_token");
            assertEquals(List.of("Bearer"), reply.result().getResponse().getHeaders(HttpHeaders.WWW_AUTHENTICATE));
        }
    }
}
