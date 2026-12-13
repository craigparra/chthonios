package org.chthonios.iam.realm.oauth;

import org.chthonios.iam.conf.SwitchableSource;
import org.chthonios.iam.realm.oauth.OAuthCalls.Reply;
import org.junit.jupiter.api.AfterEach;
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

import java.net.URI;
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
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({PROFILE_IN_MEMORY, "realms"})
@DirtiesContext
class DirectoryCredentialsTest {

    private static final String TOKEN = "/realms/default/oauth2/token";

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

    @AfterEach
    void switchOn() {
        switchable.available(true);
    }

    private Reply inForm(String id, String secret) throws Exception {
        return calls.form(TOKEN, null, "grant_type", "client_credentials", "client_id", id, "client_secret", secret);
    }

    @Test
    void anAccountSwapsItsPasswordForAToken() throws Exception {
        for (Reply reply : List.of(calls.token("default", "bob", "bobspassword"), inForm("bob", "bobspassword"))) {
            Map<String, Object> claims = claims(reply.token());
            assertEquals("bob", claims.get("sub"));
            assertEquals("bob", claims.get("azp"));
            // bob is in file-admins, which the file store grants iam:admin.
            assertEquals("iac:read iac:write iam:admin iam:tokens", claims.get("scope"));
            assertEquals(Set.of(IAM, IAC), Set.copyOf(audience(reply.token())));
            assertFalse(reply.body().containsKey("refresh_token"));
        }
    }

    @Test
    void acceptsAPasswordAsCurlSendsItAndAsOAuthSays() throws Exception {
        assertEquals("svc-file", claims(calls.token("default", "svc-file", "50%+off").token()).get("sub"));
        assertEquals("svc-file", claims(calls.token("default", "svc-file", "50%25%2Boff").token()).get("sub"));
        assertEquals("svc-file", claims(inForm("svc-file", "50%+off").token()).get("sub"));
        // The form was decoded on arrival, so decoding it again would accept a password nobody set.
        inForm("svc-file", "50%25%2Boff").refused(401, "invalid_client");
    }

    @ParameterizedTest
    @ValueSource(strings = {"space cadet", "space+cadet", "space%20cadet"})
    void acceptsANameAsCurlSendsItAndAsOAuthSays(String name) throws Exception {
        assertEquals("space cadet", claims(calls.token("default", name, "spacecadetspassword").token()).get("sub"));
    }

    @Test
    void theNameInTheTokenIsTheDirectorysSpelling() throws Exception {
        Map<String, Object> claims = claims(calls.token("default", "BOB", "bobspassword").token());
        assertEquals("bob", claims.get("sub"));
        assertEquals("bob", claims.get("azp"));
    }

    @Test
    void aRegisteredClientNeverReachesTheUserChain() throws Exception {
        Reply reply = calls.token("default", "iac", "wrong").refused(401, "invalid_client");
        assertEquals(REFUSED, reply.body().get("error_description"));

        // With the directory off, asking the chain about this name would be a 503.
        jdbc.update("insert into realm_clients (realm, client_id, secret_hash) values ('flaky', 'a b', ?)",
                "{bcrypt}" + new BCryptPasswordEncoder(4).encode("right"));
        switchable.available(false);
        try (CapturedLog log = new CapturedLog(OutageLog.class)) {
            calls.token("flaky", "a b", "wrong").refused(401, "invalid_client");
            calls.token("flaky", "a%20b", "wrong").refused(401, "invalid_client");
            assertEquals(List.of(), log.all());
            calls.token("flaky", "other", "wrong").refused(503, "temporarily_unavailable");
        }
    }

    @ParameterizedTest
    @CsvSource({"default,filebob,filepass,200", "default,svc-file,50%+off,200",
            "services,filebob,filepass,401", "services,svc-file,50%+off,200",
            "closed,filebob,filepass,401", "closed,svc-file,50%+off,401"})
    void obeysPasswordForToken(String realm, String name, String password, int status) throws Exception {
        assertEquals(status, calls.token(realm, name, password).status());
    }

    @Test
    void aRefusalLooksTheSameWhateverTheReason() throws Exception {
        List<Reply> replies = List.of(
                calls.token("closed", "svc-file", "50%+off"),
                calls.token("services", "filebob", "filepass"),
                calls.token("services", "nobody-here", "filepass"),
                calls.token("services", "svc-file", "wrong"));
        for (Reply reply : replies) {
            reply.refused(401, "invalid_client");
            assertEquals(REFUSED, reply.body().get("error_description"));
            assertEquals(replies.getFirst().result().getResponse().getContentAsString(),
                    reply.result().getResponse().getContentAsString());
        }
        assertEquals(replies.get(1).result().getResponse().getHeader(HttpHeaders.WWW_AUTHENTICATE),
                replies.get(2).result().getResponse().getHeader(HttpHeaders.WWW_AUTHENTICATE));
    }

    @Test
    void anUnavailableDirectoryIsA503() throws Exception {
        assertEquals("dora", claims(calls.token("flaky", "dora", "dorapass").token()).get("sub"));
        switchable.available(false);
        try (CapturedLog log = new CapturedLog(OutageLog.class)) {
            calls.token("flaky", "dora", "dorapass").refused(503, "temporarily_unavailable");
            calls.token("flaky", "dora", "wrong").refused(503, "temporarily_unavailable");
            // Another test may have used up this minute's warning, so any level will do.
            assertTrue(log.all().getFirst().contains("The switchable source is switched off"), log.all()::toString);
            assertFalse(log.all().toString().contains("dorapass"));
        }
        // The file comes first and knows this user, so the directory is not needed.
        assertEquals(200, calls.token("flaky", "safe", "safepass").status());
    }

    @Test
    void asksForLess() throws Exception {
        String token = calls.token("default", "bob", "bobspassword", "scope", "iac:read").token();
        assertEquals(List.of(IAC), audience(token));
        assertEquals("iac:read", claims(token).get("scope"));

        token = calls.token("default", "bob", "bobspassword", "resource", IAM).token();
        assertEquals(List.of(IAM), audience(token));
        assertEquals("iam:admin iam:tokens", claims(token).get("scope"));
    }

    @Test
    void askingForSomethingNotGrantedIsRefused() throws Exception {
        calls.token("default", "bob", "bobspassword", "scope", "iac:destroy").refused(400, "invalid_scope");
        calls.token("default", "bob", "bobspassword", "resource", "https://other.example")
                .refused(400, "invalid_target");
    }

    @ParameterizedTest
    @ValueSource(strings = {"client_id=bob&client_secret=bobspassword",
            "client_id=bob&client%5Fsecret=bobspassword",
            "client_id=viewer&client%5Fsecret=viewer-secret"})
    void credentialsInTheQueryStringAreRefused(String query) throws Exception {
        calls.send(post(URI.create(TOKEN + "?" + query)).param("grant_type", "client_credentials"))
                .refused(400, "invalid_request");
    }

    @Test
    void aFormFieldIsNeverDroppedBecauseOfTheQueryString() throws Exception {
        // Spring ignores a form field whose name appears anywhere in the query string. Ignoring the scope would
        // give more than was asked for.
        calls.send(post(URI.create(TOKEN + "?note=scope"))
                .header(HttpHeaders.AUTHORIZATION, basic("bob", "bobspassword"))
                .param("grant_type", "client_credentials").param("scope", "iac:read")).refused(400, "invalid_request");
    }

    @Test
    void credentialsThatCannotBeReadAreRefused() throws Exception {
        calls.form(TOKEN, "Basic ***", "grant_type", "client_credentials").refused(400, "invalid_request");
        calls.form(TOKEN, "Basic Ym9i", "grant_type", "client_credentials").refused(400, "invalid_request");
        calls.form(TOKEN, "Digest x", "grant_type", "client_credentials").refused(401, "invalid_client");
        calls.token("default", "bob", "").refused(401, "invalid_client");
        calls.token("default", "", "x").refused(401, "invalid_client");
        calls.form(TOKEN, null, "grant_type", "client_credentials", "client_id", "bob", "client_id", "joe",
                "client_secret", "bobspassword").refused(400, "invalid_request");
    }
}
