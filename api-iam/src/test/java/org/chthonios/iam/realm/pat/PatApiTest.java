package org.chthonios.iam.realm.pat;

import com.nimbusds.jose.crypto.factories.DefaultJWSSignerFactory;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.unboundid.ldap.listener.InMemoryDirectoryServer;
import com.unboundid.ldap.sdk.Modification;
import com.unboundid.ldap.sdk.ModificationType;
import org.chthonios.encryption.service.EncryptionService;
import org.chthonios.iam.conf.SwitchableSource;
import org.chthonios.iam.realm.RealmContext;
import org.chthonios.iam.realm.Realms;
import org.chthonios.iam.realm.browser.BrowserSecrets;
import org.chthonios.iam.realm.browser.SessionStore;
import org.chthonios.iam.realm.key.RealmKeys;
import org.chthonios.iam.realm.oauth.CapturedLog;
import org.chthonios.iam.realm.oauth.CodeGrant;
import org.chthonios.iam.realm.oauth.InteractiveTokens;
import org.chthonios.iam.realm.oauth.OAuthCalls;
import org.chthonios.iam.realm.oauth.OAuthCalls.Reply;
import org.chthonios.iam.realm.user.DuplicateUserException;
import org.chthonios.iam.realm.user.ExternalIdentities;
import org.chthonios.iam.realm.user.GroupService;
import org.chthonios.iam.realm.user.ProviderAdmission;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.server.authorization.context.AuthorizationServerContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.TestSocketUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.servlet.mvc.support.DefaultHandlerExceptionResolver;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAM;
import static org.chthonios.core.conf.Properties.IAM_DIGEST_ITERATIONS;
import static org.chthonios.core.conf.Properties.IAM_DIGEST_SALT;
import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.chthonios.iam.realm.oauth.OAuthCalls.IAC;
import static org.chthonios.iam.realm.oauth.OAuthCalls.IAM;
import static org.chthonios.iam.realm.oauth.OAuthCalls.basic;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest(properties = {
        "chthonios.service.iam.realms.default.interactive.clients[0].id=personal",
        "chthonios.service.iam.realms.default.interactive.clients[0].grants=authorization_code",
        "chthonios.service.iam.realms.default.interactive.clients[0].redirect-uris=https://personal.test/login",
        "chthonios.service.iam.realms.default.interactive.clients[0].resources=" + IAM,
        "chthonios.service.iam.realms.default.interactive.clients[0].scopes=iam:tokens",
        "chthonios.service.iam.realms.default.providers.work.issuer-uri=https://work.test",
        "chthonios.service.iam.realms.default.providers.work.client-id=iam",
        "chthonios.service.iam.realms.default.providers.work.groups-from=claim",
        "chthonios.service.iam.realms.default.providers.work.admission.allowed-groups=staff",
        "chthonios.service.iam.realms.default.providers.work.claim-ttl=5m",
        "chthonios.service.iam.realms.default.providers.linked.issuer-uri=https://linked.test",
        "chthonios.service.iam.realms.default.providers.linked.client-id=iam",
        "chthonios.service.iam.realms.default.providers.linked.groups-from=claim",
        "chthonios.service.iam.realms.default.providers.linked.admission.allowed-groups=staff",
        "chthonios.service.iam.realms.default.providers.linked.claim-ttl=5m",
        "chthonios.service.iam.realms.default.providers.linked.ldap.claim=employee_number",
        "chthonios.service.iam.realms.default.providers.linked.ldap.attribute=employeeNumber",
        "chthonios.service.iam.realms.default.providers.linked.ldap.link=true"
})
@AutoConfigureMockMvc
@ActiveProfiles({PROFILE_IN_MEMORY, "realms"})
@DirtiesContext
class PatApiTest {

    private static final int LDAP_PORT = TestSocketUtils.findAvailableTcpPort();
    private static final String REPORTS = "https://reports.example.org";
    private static final List<String> BOBS = List.of("DG-Admins", "DG-Developers", "DG-Users", "file-admins");
    private static final Map<String, Object> INACTIVE = Map.of("active", false);
    private static final String EXCHANGE = "urn:ietf:params:oauth:grant-type:token-exchange";
    private static final String USERNAME = "urn:chthonios:params:oauth:token-type:username";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private EncryptionService encryption;
    @Autowired
    private SwitchableSource switchable;
    @Autowired
    private GroupService groupService;
    @Autowired
    private Realms realms;
    @Autowired
    @Qualifier(JDBC_TEMPLATE_IAM)
    private JdbcTemplate jdbc;
    @Value(IAM_DIGEST_SALT)
    private String salt;
    @Value(IAM_DIGEST_ITERATIONS)
    private int iterations;
    private OAuthCalls calls;

    @DynamicPropertySource
    static void ldap(DynamicPropertyRegistry properties) {
        properties.add("spring.ldap.embedded.port", () -> LDAP_PORT);
    }

    @Autowired ExternalIdentities identities;
    @Autowired ProviderAdmission admission;
    @Autowired SessionStore sessions;
    @Autowired CodeGrant codes;
    @Autowired InteractiveTokens interactive;

    @Autowired InMemoryDirectoryServer directory;
    @MockitoSpyBean(name = "iamBrowserClock") Clock clock;

    private String personalGrant(String handle) {
        var verifier = BrowserSecrets.random();
        var request = new CodeGrant.Request("personal", "https://personal.test/login", IAM,
                Set.of("iam:tokens"), BrowserSecrets.digest(verifier), null, "state");
        AuthorizationServerContextHolder.setContext(new RealmContext(realms.find("default").orElseThrow(), null));
        try {
            var code = codes.issue(request, sessions.resolve("default", handle, false).orElseThrow(), true);
            return interactive.issue(codes.redeem(code, "personal", URI.create(request.redirect()), verifier))
                    .getTokenValue();
        } finally {
            AuthorizationServerContextHolder.resetContext();
        }
    }

    @Test
    void linkedPatNeverUsesPasswordMembershipOrOutlivesSnapshot() throws Exception {
        String dn = "uid=bob,ou=people,dc=dev,dc=chthonios,dc=org";
        directory.modify(dn, new Modification(ModificationType.REPLACE, "employeeNumber", "42"));
        var user = identities.resolve("default", URI.create("https://linked.test"), "linked-id",
                Map.of("groups", List.of("staff"), "employee_number", "42"));
        assertEquals("bob", user.subject());
        var evidence = admission.check(user);
        var handle = sessions.open("default", user.subject(), false, evidence);
        var grant = personalGrant(handle);
        var token = pat("default", grant, "audience", List.of(IAM));
        assertEquals(BOBS, groups("default", bob()));
        assertEquals(List.of("file-admins", "staff"), groups("default", token));
        issue("default", grant, "audience", List.of(IAM), "groups", List.of("DG-Users"))
                .refused(403, "access_denied");
        directory.shutDown(true);
        try (CapturedLog ignored = CapturedLog.ofFailures()) {
            everyEndpointIsA503("default", token);
        } finally {
            directory.startListening();
        }
        assertEquals("bob", introspect("default", token).get("sub"));
        assertEquals(Map.of("sub", "bob"), calls.asBearer("/realms/default/userinfo", token).body());
        var child = issued(issue("default", token, "audience", List.of(IAM)));
        String intact = pat("default", token, "audience", List.of(IAM));
        assertEquals("bob", introspect("default", intact).get("sub"));
        jdbc.update("update tokens set provider = null, identity_id = null, evidence_id = null, evidence_exp = null "
                + "where id = ?", child.get("id"));
        assertEquals(INACTIVE, introspect("default", (String) child.get("token")));
        doReturn(evidence.validUntil()).when(clock).instant();
        doReturn(evidence.validUntil().toEpochMilli()).when(clock).millis();
        assertEquals(INACTIVE, introspect("default", intact));
        assertEquals(BOBS, groups("default", bob()));
        assertEquals(INACTIVE, introspect("default", token));
        issue("default", token, "audience", List.of(IAM)).refused(401, "invalid_token");
    }

    @Test
    void childPatCannotExtendEvidence() throws Exception {
        var user = identities.resolve("default", URI.create("https://work.test"), UUID.randomUUID().toString(),
                Map.of("groups", List.of("staff", "finance")));
        var evidence = admission.check(user);
        var handle = sessions.open("default", user.subject(), false, evidence);
        String jwt = personalGrant(handle);
        var parent = issued(issue("default", jwt, "audience", List.of(IAM), "groups", List.of("staff"),
                "expires", Instant.now().plusSeconds(3600).toEpochMilli()));
        assertEquals(evidence.validUntil().toEpochMilli(), parent.get("expires"));
        String token = (String) parent.get("token");
        var child = issued(issue("default", token, "audience", List.of(IAM)));
        assertEquals(parent.get("expires"), child.get("expires"));
        issue("default", token, "audience", List.of(IAC)).refused(403, "access_denied");
        issue("default", token, "audience", List.of(IAM), "scope", List.of("iam:admin")).refused(403, "access_denied");
        issue("default", token, "audience", List.of(IAM), "groups", List.of("finance")).refused(403, "access_denied");
        sessions.revoke("default", handle, false);
        String derived = (String) child.get("token");
        assertEquals(List.of("staff"), groups("default", derived));
        var info = calls.asBearer("/realms/default/userinfo", derived);
        assertEquals(200, info.status());
        assertEquals(Map.of("sub", user.subject()), info.body());
        var active = introspect("default", derived);
        assertEquals(evidence.version(), active.get("evidence_id"));
        assertEquals(evidence.validUntil().getEpochSecond(), ((Number) active.get("evidence_exp")).longValue());
        jdbc.update("update tokens set identity_id = 'different' where id = ?", parent.get("id"));
        assertEquals(INACTIVE, introspect("default", token));
        jdbc.update("update external_identities set subject = 'bob' where id = ?", user.id());
        assertEquals(INACTIVE, introspect("default", derived));
    }

    @BeforeEach
    void setUp() {
        calls = new OAuthCalls(mvc, json);
        clean();
        for (String realm : List.of("default", "flaky", "partners")) {
            register(realm, "pat-service", IAM, "iam:tokens");
        }
    }

    // Other test classes share this database.
    @AfterEach
    void clean() {
        switchable.available(true);
        switchable.known(true);
        for (String table : List.of("tokens", "token_audience", "token_roles", "token_scopes")) {
            jdbc.update("delete from " + table);
        }
        jdbc.update("delete from realm_grant_scopes where grant_id in (select id from realm_grants where audience = ?)",
                REPORTS);
        jdbc.update("delete from realm_grants where audience = ?", REPORTS);
        jdbc.update("delete from realm_group_members where group_name = 'pat-writers'");
        jdbc.update("delete from realm_groups where name = 'pat-writers'");
        forgetGroups();
        jdbc.update("delete from realm_clients where client_id = 'pat-service'");
        jdbc.update("delete from realm_client_access where client_id = 'pat-service'");
    }

    private void register(String realm, String id, String audience, String scope) {
        jdbc.update("insert into realm_clients (realm, client_id, secret_hash, acts_for_users) values (?, ?, ?, true)",
                realm, id, "{bcrypt}" + new BCryptPasswordEncoder(4).encode("secret"));
        String access = "insert into realm_client_access (realm, client_id, kind, name) values (?, ?, ?, ?)";
        jdbc.update(access, realm, id, "audience", audience);
        jdbc.update(access, realm, id, "scope", scope);
    }

    private void grantReports(String user, String... scopes) {
        grantReportsTo("user", user, scopes);
    }

    private void grantReportsTo(String kind, String name, String... scopes) {
        jdbc.update("insert into realm_grants (realm, kind, name, audience) values ('default', ?, ?, ?)", kind, name,
                REPORTS);
        for (String scope : scopes) {
            jdbc.update("insert into realm_grant_scopes (grant_id, scope) select id, ? from realm_grants "
                    + "where kind = ? and name = ? and audience = ?", scope, kind, name, REPORTS);
        }
    }

    private void forgetGroups() {
        groupService.forget(realms.find("default").orElseThrow());
    }

    private String bob(String... fields) throws Exception {
        return calls.token("default", "bob", "bobspassword", fields).token();
    }

    private String dora() throws Exception {
        return calls.token("flaky", "dora", "dorapass").token();
    }

    private Reply send(String realm, String token, String body) throws Exception {
        return calls.send(post("/realms/" + realm + "/tokens").header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .contentType("application/json").content(body));
    }

    /** Asks for a PAT, with the fields' names and values in turn. */
    private Reply issue(String realm, String token, Object... fields) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>(Map.of("name", "ci"));
        for (int i = 0; i < fields.length; i += 2) {
            body.put((String) fields[i], fields[i + 1]);
        }
        return send(realm, token, json.writeValueAsString(body));
    }

    private String pat(String realm, String token, Object... fields) throws Exception {
        return (String) issued(issue(realm, token, fields)).get("token");
    }

    private static Map<String, Object> issued(Reply reply) {
        assertEquals(201, reply.status(), () -> reply.body().toString());
        return reply.body();
    }

    private Reply revoke(String realm, String token, Object id) throws Exception {
        return calls.send(delete("/realms/" + realm + "/tokens/" + id)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
    }

    private List<Map<String, Object>> list(String realm, String token) throws Exception {
        MvcResult result = mvc.perform(get("/realms/" + realm + "/tokens")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)).andReturn();
        String content = result.getResponse().getContentAsString();
        assertEquals(200, result.getResponse().getStatus(), content);
        assertTrue(result.getResponse().getHeader(HttpHeaders.CACHE_CONTROL).contains("no-store"));
        return json.readValue(content, new TypeReference<>() {
        });
    }

    private Map<String, Object> introspect(String realm, String token) throws Exception {
        Reply reply = calls.form("/realms/" + realm + "/oauth2/introspect", basic("pat-service", "secret"), "token",
                token);
        assertEquals(200, reply.status(), () -> reply.body().toString());
        return reply.body();
    }

    private static Set<String> scopes(Map<String, Object> introspected) {
        assertEquals(true, introspected.get("active"));
        Object scope = introspected.get("scope");
        return scope == null ? Set.of() : Set.of(((String) scope).split(" "));
    }

    private static Set<Object> audiences(Map<String, Object> introspected) {
        assertEquals(true, introspected.get("active"));
        return introspected.get("aud") instanceof List<?> several ? Set.copyOf(several)
                : Set.of(introspected.get("aud"));
    }

    private Object groups(String realm, String token) throws Exception {
        Reply reply = calls.asBearer("/realms/" + realm + "/groups", token);
        assertEquals(200, reply.status(), () -> reply.body().toString());
        return reply.body().get("groups");
    }

    /** Inserts a row exactly as the old code does, and returns the token. */
    private String oldPat(String id, String subject, long expires, List<String> audience, List<String> roles)
            throws Exception {
        String token = "pat-" + UUID.randomUUID();
        jdbc.update("insert into tokens (id, subject, name, digest, expires, revoked) values (?,?,?,?,?,?)", id,
                subject, "old", encryption.digest(salt, iterations, null, token), expires, false);
        audience.forEach(url -> jdbc.update("insert into token_audience (id, url) values (?,?)", id, url));
        roles.forEach(role -> jdbc.update("insert into token_roles (id, role) values (?,?)", id, role));
        return token;
    }

    private static long later() {
        return Instant.now().plusSeconds(600).toEpochMilli();
    }

    private String acting(String scope) throws Exception {
        return calls.form("/realms/default/oauth2/token", basic("pat-service", "secret"), "grant_type", EXCHANGE,
                "subject_token_type", USERNAME, "subject_token", "bob", "scope", scope).token();
    }

    @Test
    void oldMultiTargetBearerIsRefused(@Autowired RealmKeys keys) throws Exception {
        var original = SignedJWT.parse(bob());
        var audiences = List.of(IAM, IAC, "https://compute.example.org");
        var jwt = new SignedJWT(original.getHeader(),
                new JWTClaimsSet.Builder(original.getJWTClaimsSet()).audience(audiences).build());
        jwt.sign(new DefaultJWSSignerFactory().createJWSSigner(keys.signingKey(realms.find("default").orElseThrow())));
        String legacy = oldPat("ambiguous", "bob", later(), audiences, List.of("DG-USERS"));
        for (String token : List.of(jwt.serialize(), legacy)) {
            assertEquals(INACTIVE, introspect("default", token));
            calls.asBearer("/realms/default/tokens", token).refused(401, "invalid_token");
            issue("default", token, "audience", List.of(IAC)).refused(401, "invalid_token");
        }
    }

    @Test
    void ambiguousStoredPatIsInactiveEvenWithoutItsOwnerSource() throws Exception {
        String token = pat("flaky", dora(), "audience", List.of(IAM));
        for (String target : List.of(IAC, "https://compute.example.org")) {
            jdbc.update("insert into token_audience (id, url) select id, ? from tokens", target);
        }
        switchable.available(false);
        assertEquals(INACTIVE, introspect("flaky", token));
    }

    @Test
    void aPatCannotCombineApplicationsOrInheritWriteFromAnotherTarget() throws Exception {
        String compute = "https://compute.example.org";
        String user = calls.token("default", "dual", "filepass", "resource", IAM, "resource", compute).token();
        issue("default", user, "audience", List.of(compute, IAC)).refused(400, "invalid_target");
        issue("default", user, "audience", List.of(compute), "scope", List.of("iac:write"))
                .refused(403, "access_denied");
        String token = pat("default", user, "audience", List.of(compute));
        assertEquals(Set.of("iac:read"), scopes(introspect("default", token)));
        jdbc.update("insert into token_audience (id, url) select id, ? from tokens", IAC);
        assertEquals(INACTIVE, introspect("default", token));
    }

    @Test
    void aStaleDatabaseGrantCannotSupplyApplicationScopes() throws Exception {
        String token = pat("default", bob(), "audience", List.of(IAC));
        grantReports("bob", "iac:write");
        calls.token("default", "bob", "bobspassword").refused(400, "invalid_scope");
        assertEquals(INACTIVE, introspect("default", token));
    }

    @Test
    void issuesListsAndRevokes() throws Exception {
        String bob = bob();
        long before = System.currentTimeMillis();
        Reply reply = issue("default", bob, "audience", List.of(IAC, IAM), "scope", List.of("iac:read", "iam:tokens"),
                "groups", List.of("DG-Users"));
        Map<String, Object> issued = issued(reply);
        assertTrue(reply.header(HttpHeaders.CACHE_CONTROL).contains("no-store"));
        assertEquals(Set.of("id", "name", "token", "audience", "scope", "groups", "expires"), issued.keySet());
        String id = (String) issued.get("id");
        assertEquals(id, UUID.fromString(id).toString());
        assertTrue(((String) issued.get("token")).startsWith("pat-"));
        long expires = ((Number) issued.get("expires")).longValue();
        long ttl = Duration.ofMinutes(30).toMillis();
        assertTrue(expires >= before + ttl && expires <= System.currentTimeMillis() + ttl);

        Map<String, Object> shown = new LinkedHashMap<>(issued);
        shown.remove("token");
        assertEquals(List.of(shown), list("default", bob));
        assertEquals(Map.of("id", id, "name", "ci", "audience", List.of(IAC, IAM), "scope",
                List.of("iac:read", "iam:tokens"), "groups", List.of("DG-Users"), "expires", issued.get("expires")),
                shown);

        Reply revoked = revoke("default", bob, id);
        assertEquals(204, revoked.status());
        assertTrue(revoked.header(HttpHeaders.CACHE_CONTROL).contains("no-store"));
        assertEquals(List.of(), list("default", bob));
        assertEquals(INACTIVE, introspect("default", (String) issued.get("token")));
        calls.asBearer("/realms/default/groups", (String) issued.get("token")).refused(401, "invalid_token");
        revoke("default", bob, id).refused(404, "not_found");
        revoke("default", bob, "no-such-id").refused(404, "not_found");
    }

    @Test
    void theTokenIsNowhereInTheDatabaseOrTheText() throws Exception {
        String token = pat("default", bob(), "audience", List.of(IAM));
        assertFalse(jdbc.queryForList("select * from tokens").toString().contains(token));
        assertFalse(new Pat("id", "ci", token, List.of(), List.of(), null, 0).toString().contains(token));
    }

    @Test
    void aPatWorksAsABearerTokenAndIntrospects() throws Exception {
        long expires = Instant.now().plus(Duration.ofDays(300)).toEpochMilli();
        String token = pat("default", bob(), "audience", List.of(IAC), "scope", List.of("iac:read"), "expires",
                expires);

        assertEquals("bob", calls.asBearer("/realms/default/userinfo", token).body().get("sub"));
        assertEquals(BOBS, groups("default", token));
        Map<String, Object> found = introspect("default", token);
        assertEquals("bob", found.get("sub"));
        assertEquals(Set.of(IAC), audiences(found));
        assertEquals(Set.of("iac:read"), scopes(found));
        assertEquals(expires / 1000, ((Number) found.get("exp")).longValue());
        assertEquals(Set.of("active", "sub", "aud", "scope", "exp", "client_id", "token_type"), found.keySet());

        // It is not for IAM, so it cannot manage PATs.
        calls.asBearer("/realms/default/tokens", token).refused(403, "insufficient_scope");
    }

    @Test
    void scopesLeftOutAreTheCallingTokensForThoseAudiences() throws Exception {
        String bob = bob();
        assertEquals(Set.of("iac:read", "iac:write"),
                scopes(introspect("default", pat("default", bob, "audience", List.of(IAC)))));
        String narrow = pat("default", bob, "audience", List.of(IAM, IAC), "scope", List.of("iam:tokens", "iac:read"));
        Map<String, Object> child = introspect("default", pat("default", narrow, "audience", List.of(IAC, IAM)));
        assertEquals(Set.of("iam:tokens", "iac:read"), scopes(child));
    }

    @Test
    void aPatWithoutScopesStaysWithoutThem() throws Exception {
        String token = pat("default", bob(), "audience", List.of(IAC), "scope", List.of());
        Map<String, Object> found = introspect("default", token);
        assertEquals(Set.of(IAC), audiences(found));
        assertEquals(Set.of(), scopes(found));
        assertEquals(List.of(), list("default", bob()).getFirst().get("scope"));
    }

    @Test
    void introspectReportsAGroupLimit() throws Exception {
        String bob = bob();
        String limited = pat("default", bob, "audience", List.of(IAC), "groups", List.of("DG-Developers"));
        String empty = pat("default", bob, "audience", List.of(IAC), "groups", List.of());
        String unlimited = pat("default", bob, "audience", List.of(IAC));
        String old = oldPat("o1", "bob", later(), List.of(IAC), List.of("DG-DEVELOPERS", "DG-LEFT"));
        assertEquals(List.of("DG-Developers"), introspect("default", limited).get("group_limit"));
        assertEquals(List.of(), introspect("default", empty).get("group_limit"));
        assertFalse(introspect("default", unlimited).containsKey("group_limit"));
        assertEquals(List.of("DG-DEVELOPERS", "DG-LEFT"), introspect("default", old).get("group_limit"));
    }

    @Test
    void aGroupLimitHoldsForTheGroupsLookupAndForWhatGroupsAreGranted() throws Exception {
        String bob = bob();
        String token = pat("default", bob, "audience", List.of(IAM), "groups", List.of("DG-Users"));
        assertEquals(List.of("DG-Users"), groups("default", token));
        assertFalse(introspect("default", token).containsKey("groups"));
        // bob holds iam:admin only through file-admins, which the limit leaves out. Everyone is granted the other one.
        assertEquals(Set.of("iam:tokens"), scopes(introspect("default", token)));
        calls.asBearer("/realms/default/admin/users", token).refused(403, "insufficient_scope");
        for (List<String> limit : List.of(List.of("DG-Users"), List.<String>of())) {
            issue("default", bob, "audience", List.of(IAM), "scope", List.of("iam:admin"), "groups", limit)
                    .refused(403, "access_denied");
        }

        String inside = pat("default", bob, "audience", List.of(IAM), "groups", List.of("file-admins"));
        assertEquals(Set.of("iam:tokens", "iam:admin"), scopes(introspect("default", inside)));
        assertEquals(200, mvc.perform(get("/realms/default/admin/users").header(HttpHeaders.AUTHORIZATION,
                "Bearer " + inside)).andReturn().getResponse().getStatus());
        // A limit that was stored in other capitals still names the group.
        jdbc.update("update token_roles set role = upper(role)");
        assertEquals(Set.of("iam:tokens", "iam:admin"), scopes(introspect("default", inside)));
    }

    @Test
    void aGroupLimitIsAppliedAtEveryCheckAndNotOnlyWhenThePatIsMade() throws Exception {
        String token = pat("default", bob(), "audience", List.of(IAM), "scope", List.of("iam:tokens"), "groups",
                List.of("DG-Users"));
        jdbc.update("insert into token_scopes (id, scope) select id, 'iam:admin' from tokens");
        assertEquals(Set.of("iam:tokens"), scopes(introspect("default", token)));
        calls.asBearer("/realms/default/admin/users", token).refused(403, "insufficient_scope");
    }

    @Test
    void aGroupLimitLeavesWhatTheOwnerAndEveryoneAreGranted() throws Exception {
        grantReports("bob", "reports:read");
        grantReportsTo("group", "system:authenticated", "reports:list");
        grantReportsTo("group", "file-admins", "reports:write");
        String bob = bob();
        for (List<String> limit : List.of(List.of("DG-Users"), List.<String>of())) {
            Map<String, Object> issued = issued(issue("default", bob, "audience", List.of(REPORTS), "groups", limit));
            assertEquals(List.of("reports:list", "reports:read"), issued.get("scope"));
            assertEquals(Set.of("reports:list", "reports:read"),
                    scopes(introspect("default", (String) issued.get("token"))));
        }
        assertEquals(Set.of("reports:list", "reports:read", "reports:write"),
                scopes(introspect("default", pat("default", bob, "audience", List.of(REPORTS)))));
    }

    @Test
    void anAudienceHeldOnlyThroughAGroupOutsideTheLimitIsRefused() throws Exception {
        grantReportsTo("group", "file-admins", "reports:write");
        String bob = bob();
        for (List<String> limit : List.of(List.of("DG-Users"), List.<String>of())) {
            issue("default", bob, "audience", List.of(REPORTS), "groups", limit).refused(403, "access_denied");
            issue("default", bob, "audience", List.of(REPORTS, IAM), "groups", limit).refused(403, "access_denied");
        }
        String token = pat("default", bob, "audience", List.of(REPORTS), "groups", List.of("file-admins"));
        assertEquals(Set.of("reports:write"), scopes(introspect("default", token)));
        jdbc.update("update token_roles set role = 'DG-Users'");
        assertEquals(INACTIVE, introspect("default", token));
        calls.asBearer("/realms/default/groups", token).refused(401, "invalid_token");
    }

    @Test
    void aGroupTheOwnerLeavesNoLongerCountsThoughTheLimitNamesIt() throws Exception {
        grantReportsTo("group", "pat-writers", "reports:write");
        grantReports("bob", "reports:read");
        jdbc.update("insert into realm_groups (realm, name) values ('default', 'pat-writers')");
        jdbc.update("insert into realm_group_members (realm, group_name, username_key) "
                + "values ('default', 'pat-writers', 'bob')");
        forgetGroups();
        String token = pat("default", bob(), "audience", List.of(REPORTS), "groups", List.of("pat-writers"));
        assertEquals(Set.of("reports:read", "reports:write"), scopes(introspect("default", token)));

        jdbc.update("delete from realm_group_members where group_name = 'pat-writers'");
        forgetGroups();
        assertEquals(Set.of("reports:read"), scopes(introspect("default", token)));
        assertEquals(List.of(), groups("default", token));
    }

    @Test
    void aPatMadeByALimitedPatIsWorkedOutUnderTheLimit() throws Exception {
        String bob = bob();
        String parent = pat("default", bob, "audience", List.of(IAM), "groups", List.of("DG-Users", "file-admins"));
        Map<String, Object> same = issued(issue("default", parent, "audience", List.of(IAM)));
        assertEquals(List.of("iam:admin", "iam:tokens"), same.get("scope"));
        for (List<String> narrower : List.of(List.of("DG-Users"), List.<String>of())) {
            Map<String, Object> child = issued(issue("default", parent, "audience", List.of(IAM), "groups", narrower));
            assertEquals(List.of("iam:tokens"), child.get("scope"));
            assertEquals(Set.of("iam:tokens"), scopes(introspect("default", (String) child.get("token"))));
            issue("default", parent, "audience", List.of(IAM), "scope", List.of("iam:admin"), "groups", narrower)
                    .refused(403, "access_denied");
        }
    }

    @Test
    void anOldPatsLimitStillCutsOnlyTheLookup() throws Exception {
        grantReportsTo("group", "file-admins", "reports:write");
        String old = oldPat("o1", "bob", later(), List.of(IAM, REPORTS), List.of("DG-USERS"));
        assertEquals(Set.of(IAM, REPORTS), audiences(introspect("default", old)));
        assertEquals(List.of("DG-Users"), groups("default", old));

        // What it makes is a new one, so the limit it passes on counts in full.
        issue("default", old, "audience", List.of(REPORTS)).refused(403, "access_denied");
        assertEquals(List.of("iam:tokens"), issued(issue("default", old, "audience", List.of(IAM))).get("scope"));
    }

    @Test
    void aPatMadeByAPatDoesNotOutliveIt() throws Exception {
        long minute = Duration.ofMinutes(1).toMillis();
        long end = System.currentTimeMillis() + 5 * minute;
        String parent = pat("default", bob(), "audience", List.of(IAM), "expires", end);
        for (long longer : new long[]{end + 1, end + Duration.ofDays(30).toMillis()}) {
            issue("default", parent, "audience", List.of(IAM), "expires", longer).refused(403, "access_denied");
        }
        assertEquals(end, issued(issue("default", parent, "audience", List.of(IAM), "expires", end)).get("expires"));
        assertEquals(end - minute, issued(issue("default", parent, "audience", List.of(IAM), "expires", end - minute))
                .get("expires"));
        Map<String, Object> child = issued(issue("default", parent, "audience", List.of(IAM)));
        assertEquals(end, child.get("expires"));
        issue("default", (String) child.get("token"), "audience", List.of(IAM), "expires", end + 1)
                .refused(403, "access_denied");
        String old = oldPat("o1", "bob", end, List.of(IAM), List.of());
        issue("default", old, "audience", List.of(IAM), "expires", end + 1).refused(403, "access_denied");
        assertEquals(end, issued(issue("default", old, "audience", List.of(IAM))).get("expires"));
    }

    @Test
    void aPatMadeByALongLivedPatLastsAsLongAsAnAccessTokenByDefault() throws Exception {
        String parent = pat("default", bob(), "audience", List.of(IAM), "expires",
                System.currentTimeMillis() + Duration.ofDays(30).toMillis());
        long expires = ((Number) issued(issue("default", parent, "audience", List.of(IAM))).get("expires")).longValue();
        assertTrue(expires <= System.currentTimeMillis() + Duration.ofMinutes(30).toMillis());
    }

    /** The database may lower letters differently from Java. With PostgreSQL's C locale it lowers only ASCII. */
    @ParameterizedTest
    @CsvSource({"zo\u00eb,ZO\u00cb,zoe", "ann_!b,ANN_!B,annx!b", "kim,\u212aIM,tim"})
    void anOldPatWhoseOwnerWasTypedInOtherCapitalsIsListedAndRevocable(String owner, String typed, String other)
            throws Exception {
        jdbc.update("insert into realm_users (realm, username_key, username, password_hash) values ('staff', ?, ?, ?)",
                owner, owner, "{bcrypt}" + new BCryptPasswordEncoder(4).encode("ownerspass"));
        jdbc.update("insert into realm_grants (realm, kind, name, audience) values ('staff', 'user', ?, ?)", owner,
                IAM);
        jdbc.update("insert into realm_grant_scopes (grant_id, scope) select id, 'iam:tokens' from realm_grants "
                + "where realm = 'staff' and name = ?", owner);
        try {
            String token = calls.token("staff", owner, "ownerspass").token();
            oldPat("o1", typed, later(), List.of(IAM), List.of());
            oldPat("o2", owner, later(), List.of(IAC), List.of());
            oldPat("o3", other, later(), List.of(IAC), List.of());
            jdbc.update("update tokens set realm = 'staff'");
            Map<Object, Object> listed = list("staff", token).stream()
                    .collect(Collectors.toMap(pat -> pat.get("id"), pat -> pat.get("audience")));
            assertEquals(Map.of("o1", List.of(IAM), "o2", List.of(IAC)), listed);
            assertEquals(204, revoke("staff", token, "o1").status());
            assertEquals(List.of("o2"), list("staff", token).stream().map(pat -> pat.get("id")).toList());
        } finally {
            jdbc.update("delete from realm_grant_scopes where grant_id in (select id from realm_grants "
                    + "where realm = 'staff' and name = ?)", owner);
            jdbc.update("delete from realm_grants where realm = 'staff' and name = ?", owner);
            jdbc.update("delete from realm_users where realm = 'staff' and username_key = ?", owner);
        }
    }

    @Test
    void noGroupsMeansNoneAndLeftOutMeansAll() throws Exception {
        String bob = bob();
        Map<String, Object> none = issued(issue("default", bob, "audience", List.of(IAC), "groups", List.of()));
        assertEquals(List.of(), none.get("groups"));
        assertEquals(List.of(), groups("default", (String) none.get("token")));
        Map<String, Object> all = issued(issue("default", bob, "audience", List.of(IAC)));
        assertFalse(all.containsKey("groups"));
        assertEquals(BOBS, groups("default", (String) all.get("token")));
    }

    @Test
    void aLimitedPatPassesItsLimitOn() throws Exception {
        String limited = pat("default", bob(), "audience", List.of(IAM), "groups", List.of("DG-Users", "DG-Admins"));
        Map<String, Object> child = issued(issue("default", limited, "audience", List.of(IAM)));
        assertEquals(List.of("DG-Admins", "DG-Users"), child.get("groups"));
        assertEquals(List.of("DG-Admins", "DG-Users"), groups("default", (String) child.get("token")));

        String none = pat("default", bob(), "audience", List.of(IAM), "groups", List.of());
        assertEquals(List.of(), groups("default", pat("default", none, "audience", List.of(IAM))));
    }

    @Test
    void aNarrowPatCannotCreateABroaderOne() throws Exception {
        String narrow = pat("default", bob(), "audience", List.of(IAM), "scope", List.of("iam:tokens"), "groups",
                List.of("DG-Users"));
        issue("default", narrow, "audience", List.of(IAM, IAC)).refused(403, "access_denied");
        issue("default", narrow, "audience", List.of(IAM), "scope", List.of("iam:tokens", "iam:admin"))
                .refused(403, "access_denied");
        issue("default", narrow, "audience", List.of(IAM), "groups", List.of("DG-Users", "DG-Admins"))
                .refused(403, "access_denied");
        assertEquals(1, list("default", narrow).size());
    }

    @Test
    void nobodyGetsMoreThanTheyHold() throws Exception {
        String bob = bob();
        issue("default", bob, "audience", List.of(REPORTS)).refused(403, "access_denied");
        issue("default", bob, "audience", List.of(IAM), "scope", List.of("iam:groups")).refused(403, "access_denied");
        // bob holds this scope, but for the other audience.
        issue("default", bob, "audience", List.of(IAM), "scope", List.of("iac:read")).refused(403, "access_denied");
        for (String group : List.of("DG-Managers", "dg-users", "system:authenticated")) {
            issue("default", bob, "audience", List.of(IAM), "groups", List.of("DG-Users", group))
                    .refused(403, "access_denied");
        }
        assertEquals(List.of(), list("default", bob));
    }

    @Test
    void anAudienceLostSinceTheCallingTokenWasMadeIsRefused() throws Exception {
        grantReports("bob", "reports:read");
        String bob = bob();
        jdbc.update("delete from realm_grants where audience = ?", REPORTS);
        issue("default", bob, "audience", List.of(IAM, REPORTS)).refused(403, "access_denied");
    }

    @Test
    void losingAGrantNarrowsThePat() throws Exception {
        grantReports("bob", "reports:read", "reports:write");
        String token = pat("default", bob(), "audience", List.of(REPORTS));
        String wider = pat("default", bob(), "audience", List.of(REPORTS, IAC), "scope",
                List.of("reports:read", "iac:read"));
        assertEquals(Set.of("reports:read", "reports:write"), scopes(introspect("default", token)));

        jdbc.update("delete from realm_grant_scopes where scope = 'reports:write'");
        assertEquals(Set.of("reports:read"), scopes(introspect("default", token)));
        jdbc.update("delete from realm_grant_scopes where scope = 'reports:read'");
        assertEquals(Set.of(), scopes(introspect("default", token)));
        assertEquals(Set.of(REPORTS), audiences(introspect("default", token)));

        jdbc.update("delete from realm_grants where audience = ?", REPORTS);
        assertEquals(INACTIVE, introspect("default", token));
        calls.asBearer("/realms/default/groups", token).refused(401, "invalid_token");
        assertEquals(Set.of(IAC), audiences(introspect("default", wider)));
        assertEquals(Set.of("iac:read"), scopes(introspect("default", wider)));
    }

    @Test
    void aScopeHeldOnlyForAnAudienceThePatIsNotForDoesNotCount() throws Exception {
        grantReports("bob", "shared");
        String token = pat("default", bob(), "audience", List.of(REPORTS, IAC), "scope", List.of("shared", "iac:read"));
        jdbc.update("delete from realm_grant_scopes where scope = 'shared'");
        jdbc.update("update token_scopes set scope = 'iam:tokens' where scope = 'shared'");
        assertEquals(Set.of("iac:read"), scopes(introspect("default", token)));
    }

    @Test
    void aPatStopsWhenItsOwnerLeaves() throws Exception {
        String token = pat("flaky", dora(), "audience", List.of(IAM));
        assertEquals("dora", introspect("flaky", token).get("sub"));
        String jwt = dora();
        switchable.known(false);
        assertEquals(INACTIVE, introspect("flaky", token));
        for (String path : List.of("groups", "userinfo", "tokens")) {
            calls.asBearer("/realms/flaky/" + path, token).refused(401, "invalid_token");
        }
        issue("flaky", jwt, "audience", List.of(IAM)).refused(401, "invalid_token");
    }

    @Test
    void anOwnerWhoseNameSeveralDirectoryEntriesHaveIsNobody() throws Exception {
        String jwt = dora();
        String token = pat("flaky", jwt, "audience", List.of(IAM));
        jdbc.update("insert into realm_client_access (realm, client_id, kind, name) "
                + "values ('flaky', 'pat-service', 'scope', 'iam:groups')");
        String service = calls.token("flaky", "pat-service", "secret").token();
        assertEquals(200, calls.asBearer("/realms/flaky/groups?subject=dora", service).status());

        switchable.fault(new DuplicateUserException("two entries"));
        try {
            calls.token("flaky", "dora", "dorapass").refused(401, "invalid_client");
            assertEquals(INACTIVE, introspect("flaky", token));
            calls.asBearer("/realms/flaky/groups", token).refused(401, "invalid_token");
            calls.asBearer("/realms/flaky/groups?subject=dora", service).refused(404, "user_not_found");
            calls.form("/realms/flaky/oauth2/token", basic("pat-service", "secret"), "grant_type", EXCHANGE,
                    "subject_token_type", USERNAME, "subject_token", "dora").refused(400, "invalid_grant");
            assertEquals(200, calls.token("flaky", "safe", "safepass").status());
        } finally {
            switchable.fault(null);
        }
    }

    @Test
    void anUnavailableDirectoryIsA503NotInactive() throws Exception {
        String jwt = dora();
        String token = pat("flaky", jwt, "audience", List.of(IAM));
        switchable.available(false);
        try (CapturedLog log = CapturedLog.ofFailures()) {
            everyEndpointIsA503("flaky", token);
            issue("flaky", jwt, "audience", List.of(IAM)).refused(503, "temporarily_unavailable");
            assertFalse(log.all().toString().contains(token));
        }
    }

    private void everyEndpointIsA503(String realm, String token) throws Exception {
        for (String path : List.of("groups", "userinfo", "tokens")) {
            calls.asBearer("/realms/" + realm + "/" + path, token).refused(503, "temporarily_unavailable");
        }
        issue(realm, token, "audience", List.of(IAM)).refused(503, "temporarily_unavailable");
        revoke(realm, token, "x").refused(503, "temporarily_unavailable");
        calls.form("/realms/" + realm + "/oauth2/introspect", basic("pat-service", "secret"), "token", token)
                .refused(503, "temporarily_unavailable");
    }

    @Test
    void aDatabaseThatCannotAnswerIsA503() throws Exception {
        String bob = bob();
        String token = pat("default", bob, "audience", List.of(IAM));
        jdbc.execute("alter table tokens rename to tokens_away");
        try (CapturedLog log = CapturedLog.ofFailures()) {
            everyEndpointIsA503("default", token);
            calls.asBearer("/realms/default/tokens", bob).refused(503, "temporarily_unavailable");
            issue("default", bob, "audience", List.of(IAM)).refused(503, "temporarily_unavailable");
            revoke("default", bob, "x").refused(503, "temporarily_unavailable");
            revokeAtOAuth(token).refused(503, "temporarily_unavailable");
            assertFalse(log.all().toString().contains(token));
        } finally {
            jdbc.execute("alter table tokens_away rename to tokens");
        }
        assertEquals("bob", introspect("default", token).get("sub"));
    }

    @Test
    void aPatIsStoredWholeOrNotAtAll() throws Exception {
        String bob = bob();
        jdbc.execute("alter table token_roles rename to token_roles_away");
        try (CapturedLog ignored = CapturedLog.ofFailures()) {
            issue("default", bob, "audience", List.of(IAM), "groups", List.of("DG-Users"))
                    .refused(503, "temporarily_unavailable");
        } finally {
            jdbc.execute("alter table token_roles_away rename to token_roles");
        }
        for (String table : List.of("tokens", "token_audience", "token_scopes", "token_roles")) {
            assertEquals(0, jdbc.queryForObject("select count(*) from " + table, Integer.class), table);
        }
    }

    @Test
    void anOldPatKeepsItsAudienceAndGroups() throws Exception {
        long expires = later();
        String token = oldPat("o1", "bob", expires, List.of(IAM), List.of("DG-DEVELOPERS"));

        Map<String, Object> found = introspect("default", token);
        assertEquals("bob", found.get("sub"));
        assertEquals(Set.of(IAM), audiences(found));
        // bob is granted iam:admin too, but it is not shipped.
        assertEquals(Set.of("iam:tokens"), scopes(found));
        // The old service writes group names in capitals. The limit still holds, and the directory's spelling is shown.
        assertEquals(List.of("DG-Developers"), groups("default", token));

        assertEquals(List.of(Map.of("id", "o1", "name", "old", "audience", List.of(IAM), "scope",
                List.of("iam:tokens"), "groups", List.of("DG-DEVELOPERS"), "expires", expires)),
                list("default", token));
        assertEquals(1, foundByThePreviousRelease(token).size());
        assertEquals(204, revoke("default", bob(), "o1").status());
        assertEquals(List.of(), foundByThePreviousRelease(token));
        assertEquals(INACTIVE, introspect("default", token));
    }

    @Test
    void anOldPatsOtherAudiencesStayWithoutScopesWhileGranted() throws Exception {
        grantReports("bob", "reports:read");
        String token = oldPat("o1", "BOB", later(), List.of(IAC, REPORTS, "https://gone.example.org"),
                List.of("DG-Users"));
        Map<String, Object> found = introspect("default", token);
        assertEquals("bob", found.get("sub"));
        assertEquals(Set.of(IAC, REPORTS), audiences(found));
        assertEquals(Set.of("iac:read", "iac:write"), scopes(found));
        assertEquals(List.of("DG-Users"), groups("default", token));
        assertEquals(List.of(), groups("default", oldPat("o2", "bob", later(), List.of(IAC), List.of())));

        assertEquals(Set.of("o1", "o2"), Set.copyOf(list("default", bob()).stream().map(p -> p.get("id")).toList()));
        assertEquals(204, revoke("default", bob(), "o1").status());
        assertEquals(INACTIVE, introspect("default", token));
    }

    @Test
    void anOldPatPassesItsGroupsOnAsTheDirectorySpellsThem() throws Exception {
        String token = oldPat("o1", "bob", later(), List.of(IAM), List.of("DG-USERS", "DG-DEVELOPERS", "DG-LEFT"));
        Map<String, Object> inherited = issued(issue("default", token, "audience", List.of(IAM)));
        // bob is not in the last one now. It stays part of the limit in case he is again.
        assertEquals(List.of("DG-Developers", "DG-LEFT", "DG-Users"), inherited.get("groups"));
        assertEquals(List.of("DG-Developers", "DG-Users"), groups("default", (String) inherited.get("token")));

        for (String asked : List.of("DG-Users", "DG-USERS", "dg-users")) {
            assertEquals(List.of("DG-Users"), issued(issue("default", token, "audience", List.of(IAM), "groups",
                    List.of(asked))).get("groups"));
        }
        for (String asked : List.of("DG-Admins", "DG-ADMINS", "DG-LEFT")) {
            issue("default", token, "audience", List.of(IAM), "groups", List.of(asked)).refused(403, "access_denied");
        }
    }

    /** The lookup of the release before realms, which may still run beside this one on the same database. */
    private List<Map<String, Object>> foundByThePreviousRelease(String token) throws Exception {
        return jdbc.queryForList("select id, subject, name, digest, expires, revoked from tokens where digest = ? and "
                + "revoked = false and expires >= ?", encryption.digest(salt, iterations, null, token),
                System.currentTimeMillis());
    }

    @Test
    void thePreviousReleaseFindsOldPatsButNeverNewOnes() throws Exception {
        assertEquals(List.of(), foundByThePreviousRelease(pat("default", bob(), "audience", List.of(IAC), "scope",
                List.of("iac:read"))));
        assertEquals(List.of(), foundByThePreviousRelease(pat("flaky", dora(), "audience", List.of(IAM))));
        assertEquals("o1", foundByThePreviousRelease(oldPat("o1", "bob", later(), List.of(IAM), List.of()))
                .getFirst().get("ID"));
    }

    @Test
    void neitherKindOfPatIsAcceptedAsTheOther() throws Exception {
        String fresh = pat("default", bob(), "audience", List.of(IAM));
        String old = oldPat("o1", "bob", later(), List.of(IAM), List.of());
        assertEquals(true, introspect("default", fresh).get("active"));
        assertEquals(true, introspect("default", old).get("active"));

        jdbc.update("update tokens set scopes_from_audience = not scopes_from_audience");
        for (String token : List.of(fresh, old)) {
            assertEquals(INACTIVE, introspect("default", token));
            calls.asBearer("/realms/default/groups", token).refused(401, "invalid_token");
            assertEquals(200, revokeAtOAuth(token).status());
        }
    }

    @Test
    void aRowThatNamesNoUserOrHasExpiredIsInactive() throws Exception {
        int id = 0;
        for (String subject : List.of("nobody", "client:pat-service", " bob", "bob\n", "bob\u0001")) {
            assertEquals(INACTIVE, introspect("default", oldPat("o" + id++, subject, later(), List.of(IAM),
                    List.of())), subject);
        }
        assertEquals(INACTIVE, introspect("default", oldPat("expired", "bob", System.currentTimeMillis() - 1,
                List.of(IAM), List.of())));
        assertEquals(INACTIVE, introspect("default", "pat-unknown"));
        assertEquals(INACTIVE, introspect("default", "pat-"));
        assertEquals(INACTIVE, introspect("default", "pat-\u0000"));
    }

    @Test
    void aPatFromAnotherRealmIsRefused() throws Exception {
        String defaults = pat("default", bob(), "audience", List.of(IAC));
        String doras = pat("flaky", dora(), "audience", List.of(IAM));
        // The partners realm has its own bob.
        assertEquals(INACTIVE, introspect("partners", defaults));
        calls.asBearer("/realms/partners/groups", defaults).refused(401, "invalid_token");
        assertEquals(INACTIVE, introspect("default", doras));
        calls.asBearer("/realms/default/groups", doras).refused(401, "invalid_token");
    }

    @Test
    void onlyTheOwnersPatsOfThisRealmAreListedOrRevoked() throws Exception {
        String bob = bob();
        String ben = calls.token("default", "ben", "benspassword").token();
        Object bobs = issued(issue("default", bob, "audience", List.of(IAM))).get("id");
        Object bens = issued(issue("default", ben, "audience", List.of(IAM))).get("id");
        jdbc.update("insert into tokens (id, subject, name, digest, expires, revoked, realm) "
                + "values ('elsewhere', 'bob', 'x', 'd', ?, false, 'partners')", later());

        assertEquals(List.of(bobs), list("default", bob).stream().map(p -> p.get("id")).toList());
        assertEquals(List.of(bens), list("default", ben).stream().map(p -> p.get("id")).toList());
        revoke("default", bob, bens).refused(404, "not_found");
        revoke("default", bob, "elsewhere").refused(404, "not_found");
        assertEquals(2, jdbc.queryForObject("select count(*) from tokens where revoked = false and id <> ?",
                Integer.class, bobs));
    }

    private void everyOperationIsRefused(String token, String error) throws Exception {
        String id = (String) issued(issue("default", bob(), "audience", List.of(IAM))).get("id");
        calls.asBearer("/realms/default/tokens", token).refused(403, error);
        issue("default", token, "audience", List.of(IAM)).refused(403, error);
        revoke("default", token, id).refused(403, error);
        assertEquals(1, jdbc.queryForObject("select count(*) from tokens where revoked = false", Integer.class));
    }

    @Test
    void aServiceActingForAUserMayNotManageTheirPats() throws Exception {
        String token = acting("iam:tokens");
        assertEquals("iam:tokens", OAuthCalls.claims(token).get("scope"));
        everyOperationIsRefused(token, "access_denied");
    }

    @Test
    void aClientCannotOwnPats() throws Exception {
        everyOperationIsRefused(calls.token("default", "pat-service", "secret").token(), "access_denied");
    }

    @Test
    void theAudienceAndScopeAreNeeded() throws Exception {
        everyOperationIsRefused(bob("resource", IAC), "insufficient_scope");
        clean();
        everyOperationIsRefused(bob("scope", "iam:admin"), "insufficient_scope");
        for (Reply reply : List.of(calls.fetch("/realms/default/tokens"), send("default", "junk", "{}"),
                send("default", "pat-junk", "{}"), revoke("default", "pat-junk", "x"))) {
            reply.refused(401, "invalid_token");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", "null", "[]", "\"x\"", "{", "{} {}",
            "{'name':'x'}",
            "{'name':'x','audience':null}",
            "{'name':'x','audience':[]}",
            "{'name':'x','audience':'IAM'}",
            "{'name':'x','audience':{}}",
            "{'name':'x','audience':['IAM','IAM']}",
            "{'name':'x','audience':['IAM','']}",
            "{'name':'x','audience':['IAM',' ']}",
            "{'name':'x','audience':['IAM',null]}",
            "{'name':'x','audience':['IAM',5]}",
            "{'name':'x','audience':['IAM','a\\u0000b']}",
            "{'audience':['IAM']}",
            "{'name':null,'audience':['IAM']}",
            "{'name':'','audience':['IAM']}",
            "{'name':' \\t','audience':['IAM']}",
            "{'name':'a\\u0000b','audience':['IAM']}",
            "{'name':'a\\nb','audience':['IAM']}",
            "{'name':'a\\ud800b','audience':['IAM']}",
            "{'name':5,'audience':['IAM']}",
            "{'name':true,'audience':['IAM']}",
            "{'name':['x'],'audience':['IAM']}",
            "{'name':'x','name':'y','audience':['IAM']}",
            "{'name':'x','audience':['IAM'],'scope':'iam:tokens'}",
            "{'name':'x','audience':['IAM'],'scope':''}",
            "{'name':'x','audience':['IAM'],'scope':[null]}",
            "{'name':'x','audience':['IAM'],'scope':['iam:tokens','iam:tokens']}",
            "{'name':'x','audience':['IAM'],'scope':['']}",
            "{'name':'x','audience':['IAM'],'scope':[true]}",
            "{'name':'x','audience':['IAM'],'groups':''}",
            "{'name':'x','audience':['IAM'],'groups':'DG-Users'}",
            "{'name':'x','audience':['IAM'],'groups':['DG-Users','DG-Users']}",
            "{'name':'x','audience':['IAM'],'groups':['a\\u0007b']}",
            "{'name':'x','audience':['IAM'],'group':['DG-Users']}",
            "{'name':'x','audience':['IAM'],'expires':'4000000000000'}",
            "{'name':'x','audience':['IAM'],'expires':''}",
            "{'name':'x','audience':['IAM'],'expires':1.5}",
            "{'name':'x','audience':['IAM'],'expires':true}",
            "{'name':'x','audience':['IAM'],'expires':[]}",
            "{'name':'x','audience':['IAM'],'expires':0}",
            "{'name':'x','audience':['IAM'],'expires':-1}",
            "{'name':'x','audience':['IAM'],'expires':9223372036854775807}",
            "{'name':'x','audience':['IAM'],'expires':92233720368547758070}"})
    void aRequestThatMakesNoSenseIsA400(String body) throws Exception {
        try (CapturedLog log = CapturedLog.ofFailures()) {
            send("default", bob(), body.replace('\'', '"').replace("\"IAM\"", "\"" + IAM + "\""))
                    .refused(400, "invalid_request");
            assertEquals(List.of(), log.all());
        }
        assertEquals(0, jdbc.queryForObject("select count(*) from tokens", Integer.class));
    }

    @Test
    void valuesMustFitTheirColumns() throws Exception {
        String bob = bob();
        String fits = "x".repeat(256);
        String tooLong = fits + "x";
        assertEquals(fits, issued(issue("default", bob, "audience", List.of(IAM), "name", fits)).get("name"));
        issue("default", bob, "audience", List.of(IAM), "name", tooLong).refused(400, "invalid_request");
        issue("default", bob, "audience", List.of(tooLong)).refused(400, "invalid_request");
        issue("default", bob, "audience", List.of(IAM), "scope", List.of(tooLong)).refused(400, "invalid_request");
        issue("default", bob, "audience", List.of(IAM), "groups", List.of(tooLong)).refused(400, "invalid_request");
        revoke("default", bob, "x".repeat(600)).refused(404, "not_found");
    }

    @Test
    void itLastsAYearAtMost() throws Exception {
        String bob = bob();
        Instant year = Instant.now().plus(Duration.ofDays(365));
        issued(issue("default", bob, "audience", List.of(IAM), "expires",
                year.minus(Duration.ofHours(1)).toEpochMilli()));
        issue("default", bob, "audience", List.of(IAM), "expires", year.plus(Duration.ofDays(2)).toEpochMilli())
                .refused(400, "invalid_request");
        issue("default", bob, "audience", List.of(IAM), "expires", System.currentTimeMillis() - 1)
                .refused(400, "invalid_request");
    }

    @Test
    void theRevokeEndpointPointsToTokens() throws Exception {
        grantReports("bob");
        String token = pat("default", bob(), "audience", List.of(REPORTS));
        for (boolean granted : new boolean[]{true, false}) {
            if (!granted) {
                jdbc.update("delete from realm_grants where audience = ?", REPORTS);
            }
            assertEquals(granted, introspect("default", token).get("active"));
            Reply reply = revokeAtOAuth(token).refused(400, "unsupported_token_type");
            assertTrue(((String) reply.body().get("error_description")).contains("/tokens"));
        }
        assertEquals(200, revokeAtOAuth("pat-unknown").status());
        assertEquals(204, revoke("default", bob(), list("default", bob()).getFirst().get("id")).status());
        assertEquals(200, revokeAtOAuth(token).status());
    }

    private Reply revokeAtOAuth(String token) throws Exception {
        return calls.form("/realms/default/oauth2/revoke", basic("pat-service", "secret"), "token", token);
    }

    @Test
    void otherMethodsAndTypesAreRefused() throws Exception {
        String bob = bob();
        List<Reply> replies = new ArrayList<>();
        replies.add(calls.send(get("/realms/default/tokens/x").header(HttpHeaders.AUTHORIZATION, "Bearer " + bob)));
        replies.add(calls.send(delete("/realms/default/tokens").header(HttpHeaders.AUTHORIZATION, "Bearer " + bob)));
        for (Reply reply : replies) {
            reply.refused(404, "not_found");
        }
        try (CapturedLog ignored = new CapturedLog(DefaultHandlerExceptionResolver.class)) {
            calls.send(post("/realms/default/tokens").header(HttpHeaders.AUTHORIZATION, "Bearer " + bob)
                    .contentType("application/x-www-form-urlencoded").content("name=x"))
                    .refused(415, "invalid_request");
        }
    }
}
