package org.chthonios.iam.realm.oauth;

import ch.qos.logback.classic.Level;
import org.chthonios.iam.conf.SwitchableSource;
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
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAM;
import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.chthonios.iam.realm.oauth.OAuthCalls.IAC;
import static org.chthonios.iam.realm.oauth.OAuthCalls.IAM;
import static org.chthonios.iam.realm.oauth.OAuthCalls.audience;
import static org.chthonios.iam.realm.oauth.OAuthCalls.basic;
import static org.chthonios.iam.realm.oauth.OAuthCalls.claims;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

// The machine client "reader" must not leak into contexts that register a public client with that ID.
@SpringBootTest(properties = "chthonios.service.iam.db.jdbc-url=jdbc:h2:mem:act_for_user;"
        + "INIT=CREATE SCHEMA IF NOT EXISTS IAM\\\\;SET SCHEMA IAM")
@AutoConfigureMockMvc
@ActiveProfiles({PROFILE_IN_MEMORY, "realms"})
@DirtiesContext
class ActForUserTest {

    private static final String EXCHANGE = "urn:ietf:params:oauth:grant-type:token-exchange";
    private static final String USERNAME = "urn:chthonios:params:oauth:token-type:username";
    private static final String ACCESS_TOKEN = "urn:ietf:params:oauth:token-type:access_token";
    private static final String AS_IAC = basic("iac", "iac-secret");
    private static final String AS_VIEWER = basic("viewer", "viewer-secret");

    @Autowired
    private MockMvc mvc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private SwitchableSource switchable;
    @Autowired
    @Qualifier(JDBC_TEMPLATE_IAM)
    private JdbcTemplate jdbc;
    private OAuthCalls calls;

    @BeforeEach
    void setUp() {
        calls = new OAuthCalls(mvc, json);
    }

    private Reply act(String realm, String authorization, String username, String... more) throws Exception {
        List<String> fields = new ArrayList<>(List.of("grant_type", EXCHANGE, "subject_token_type", USERNAME,
                "subject_token", username));
        fields.addAll(List.of(more));
        return calls.form("/realms/" + realm + "/oauth2/token", authorization, fields.toArray(String[]::new));
    }

    private void register(String realm, String id, String audience, String... scopes) {
        jdbc.update("insert into realm_clients (realm, client_id, secret_hash, acts_for_users) values (?, ?, ?, true)",
                realm, id, "{bcrypt}" + new BCryptPasswordEncoder(4).encode("secret"));
        String access = "insert into realm_client_access (realm, client_id, kind, name) values (?, ?, ?, ?)";
        jdbc.update(access, realm, id, "audience", audience);
        for (String scope : scopes) {
            jdbc.update(access, realm, id, "scope", scope);
        }
    }

    @Test
    void aClientCannotCombineTheUsersApplicationGrants() throws Exception {
        String client = basic("dual-reader", "viewer-secret");
        act("default", client, "dual").refused(400, "invalid_target");
        String token = act("default", client, "dual", "resource", "https://compute.example.org").token();
        assertEquals(List.of("https://compute.example.org"), audience(token));
        assertEquals("iac:read", claims(token).get("scope"));
    }

    @Test
    void aNamedServiceActsForAUserForTenSeconds() throws Exception {
        Reply reply = act("default", AS_IAC, "BOB");
        Map<String, Object> claims = claims(reply.token());

        assertEquals("bob", claims.get("sub"));
        assertEquals("iac", claims.get("azp"));
        assertEquals(Map.of("sub", "client:iac"), claims.get("act"));
        assertEquals(10L, (long) claims.get("exp") - (long) claims.get("iat"));
        // bob holds none of the scopes iac may pass on, but iac can still read his groups.
        assertEquals(List.of(IAM), audience(reply.token()));
        assertEquals(Set.of("iss", "sub", "aud", "azp", "act", "iat", "nbf", "exp", "jti"), claims.keySet());

        assertEquals(Set.of("access_token", "token_type", "expires_in", "issued_token_type"), reply.body().keySet());
        assertEquals("Bearer", reply.body().get("token_type"));
        assertEquals(ACCESS_TOKEN, reply.body().get("issued_token_type"));
        assertTrue(((Number) reply.body().get("expires_in")).longValue() <= 10);
        assertTrue(reply.header(HttpHeaders.CACHE_CONTROL).contains("no-store"));
        assertEquals("bob", calls.asBearer("/realms/default/groups", reply.token()).body().get("subject"));
    }

    @Test
    void eachActingTokenIsLoggedOnceWithoutTheToken() throws Exception {
        try (CapturedLog log = new CapturedLog(ActForUser.class)) {
            String token = act("default", AS_IAC, "BOB").token();
            act("default", AS_IAC, "nobody").refused(400, "invalid_grant");
            act("default", AS_VIEWER, "bob").refused(400, "unauthorized_client");

            assertEquals(List.of("Issued a token to client 'iac' that acts for user 'bob' in realm 'default', jti "
                    + claims(token).get("jti")), log.at(Level.INFO));
            assertEquals(1, log.all().size());
        }
    }

    @Test
    void aNameCannotBreakTheLogLine() throws Exception {
        String name = "eve' in realm 'x', jti 1\u2028Issued\u202e\\";
        register("staff", "breaker", IAM);
        jdbc.update("insert into realm_users (realm, username_key, username) values ('staff', ?, ?)",
                name.toLowerCase(Locale.ROOT), name);
        jdbc.update("insert into realm_grants (realm, kind, name, audience) values ('staff', 'user', ?, ?)",
                name.toLowerCase(Locale.ROOT), IAM);
        try (CapturedLog log = new CapturedLog(ActForUser.class)) {
            String token = act("staff", basic("breaker", "secret"), name).token();
            assertEquals(List.of("Issued a token to client 'breaker' that acts for user 'eve\\u0027 in realm "
                    + "\\u0027x\\u0027, jti 1\\u2028Issued\\u202e\\u005c' in realm 'staff', jti "
                    + claims(token).get("jti")), log.all());
        } finally {
            jdbc.update("delete from realm_grants where realm = 'staff' and audience = ?", IAM);
            jdbc.update("delete from realm_users where realm = 'staff' and username = ?", name);
            jdbc.update("delete from realm_clients where client_id = 'breaker'");
            jdbc.update("delete from realm_client_access where client_id = 'breaker'");
        }
    }

    @Test
    void introspectTellsWhoActs() throws Exception {
        Map<String, Object> found = calls.form("/realms/default/oauth2/introspect", AS_VIEWER, "token",
                act("default", AS_IAC, "bob").token()).body();
        assertEquals(true, found.get("active"));
        assertEquals("bob", found.get("sub"));
        assertEquals("iac", found.get("client_id"));
        assertEquals(Map.of("sub", "client:iac"), found.get("act"));
    }

    @Test
    void otherClientsCannot() throws Exception {
        act("default", AS_VIEWER, "bob").refused(400, "unauthorized_client");
        // The reply must not tell such a client which names exist.
        act("default", AS_VIEWER, "nobody").refused(400, "unauthorized_client");
        act("default", basic("iac", "wrong"), "bob").refused(401, "invalid_client");
        act("default", null, "bob").refused(401, "invalid_client");
    }

    @Test
    void anAccountCannot() throws Exception {
        act("default", basic("bob", "bobspassword"), "bob").refused(401, "invalid_client");
        act("default", null, "bob", "client_id", "bob", "client_secret", "bobspassword")
                .refused(401, "invalid_client");
    }

    @Test
    void theClientsOwnLimitsStillApply() throws Exception {
        act("default", AS_IAC, "bob", "scope", "iam:admin").refused(400, "invalid_scope");
        act("default", AS_IAC, "bob", "resource", IAC).refused(400, "invalid_target");

        register("default", "reader", IAC, "iac:read", "iac:delete");
        String reader = basic("reader", "secret");
        for (String token : List.of(act("default", reader, "bob").token(),
                act("default", reader, "bob", "scope", "iac:write  iac:read", "resource", IAC, "resource", IAM)
                        .token())) {
            assertEquals(List.of(IAC), audience(token));
            assertEquals("iac:read", claims(token).get("scope"));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"nobody", "client:iac", " bob", "bob\n", "b\u0000b"})
    void anUnknownUserIsRefused(String username) throws Exception {
        act("default", AS_IAC, username).refused(400, "invalid_grant");
    }

    @Test
    void anUnavailableDirectoryIsA503() throws Exception {
        register("flaky", "actor", IAC, "iac:read");
        switchable.available(false);
        try (CapturedLog log = CapturedLog.ofFailures()) {
            act("flaky", basic("actor", "secret"), "dora").refused(503, "temporarily_unavailable");
            assertFalse(log.all().isEmpty());
        } finally {
            switchable.available(true);
        }
        assertEquals("dora", claims(act("flaky", basic("actor", "secret"), "dora").token()).get("sub"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"access_token", "jwt", "id_token", "refresh_token", "saml2"})
    void noStandardSubjectTokenTypeWorks(String type) throws Exception {
        String token = calls.token("default", "iac", "iac-secret").token();
        calls.form("/realms/default/oauth2/token", AS_IAC, "grant_type", EXCHANGE, "subject_token", token,
                "subject_token_type", "urn:ietf:params:oauth:token-type:" + type).refused(400, "invalid_request");
    }

    @ParameterizedTest
    @CsvSource({"actor_token,x", "actor_token_type,urn:ietf:params:oauth:token-type:access_token", "audience,iac",
            "requested_token_type,urn:ietf:params:oauth:token-type:jwt",
            "requested_token_type,urn:ietf:params:oauth:token-type:refresh_token", "requested_token_type,junk",
            "subject_token,ben", "subject_token_type,urn:chthonios:params:oauth:token-type:username"})
    void whatIsNotOfferedOrIsRepeatedIsRefused(String field, String value) throws Exception {
        act("default", AS_IAC, "bob", field, value).refused(400, "invalid_request");
    }

    @Test
    void theScopeMayBeSentOnlyOnce() throws Exception {
        // Ignoring either one could give more than was asked for.
        act("default", AS_IAC, "bob", "scope", "", "scope", "iam:groups").refused(400, "invalid_request");
    }

    @Test
    void theUserMustBeNamed() throws Exception {
        act("default", AS_IAC, "").refused(400, "invalid_request");
        calls.form("/realms/default/oauth2/token", AS_IAC, "grant_type", EXCHANGE, "subject_token_type", USERNAME)
                .refused(400, "invalid_request");
        calls.form("/realms/default/oauth2/token", AS_IAC, "grant_type", EXCHANGE, "subject_token", "bob")
                .refused(400, "invalid_request");
    }

    @Test
    void anAccessTokenMayBeAskedForByName() throws Exception {
        assertEquals("bob", claims(act("default", AS_IAC, "bob", "requested_token_type", ACCESS_TOKEN).token())
                .get("sub"));
    }
}
