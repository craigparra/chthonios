package org.chthonios.iam.realm.user;

import org.chthonios.core.sdk.Iam;
import org.chthonios.iam.realm.oauth.OAuthCalls;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAM;
import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * The realm {@code people} signs in through an Entra tenant and through Google; {@code others} is another realm whose
 * client holds the scope.
 */
// The bus answers through the running servlet, so the server is started.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "chthonios.service.iam.realms.people.sources=file",
        "chthonios.service.iam.realms.people.providers.entra.issuer-uri=" + IdentitiesApiTest.ENTRA,
        "chthonios.service.iam.realms.people.providers.entra.client-id=iam",
        "chthonios.service.iam.realms.people.providers.entra.groups-from=claim",
        "chthonios.service.iam.realms.people.providers.entra.admission.allow-all=true",
        "chthonios.service.iam.realms.people.providers.google.issuer-uri=" + IdentitiesApiTest.GOOGLE,
        "chthonios.service.iam.realms.people.providers.google.client-id=iam",
        "chthonios.service.iam.realms.people.providers.google.groups-from=claim",
        "chthonios.service.iam.realms.people.providers.google.admission.allow-all=true",
        "chthonios.service.iam.realms.people.clients[0].id=identities",
        "chthonios.service.iam.realms.people.clients[0].secret=" + DirectoryApiTest.HASH,
        "chthonios.service.iam.realms.people.clients[0].audiences=${chthonios.service.iam.audience}",
        "chthonios.service.iam.realms.people.clients[0].scopes=iam:identities",
        "chthonios.service.iam.realms.people.clients[1].id=groups",
        "chthonios.service.iam.realms.people.clients[1].secret=" + DirectoryApiTest.HASH,
        "chthonios.service.iam.realms.people.clients[1].audiences=${chthonios.service.iam.audience}",
        "chthonios.service.iam.realms.people.clients[1].scopes=iam:groups",
        "chthonios.service.iam.realms.others.sources=file",
        "chthonios.service.iam.realms.others.clients[0].id=identities",
        "chthonios.service.iam.realms.others.clients[0].secret=" + DirectoryApiTest.HASH,
        "chthonios.service.iam.realms.others.clients[0].audiences=${chthonios.service.iam.audience}",
        "chthonios.service.iam.realms.others.clients[0].scopes=iam:identities"})
@AutoConfigureMockMvc
@ActiveProfiles({PROFILE_IN_MEMORY, "realms"})
@DirtiesContext
class IdentitiesApiTest {

    static final String TENANT = "11111111-2222-4333-8444-555555555555";
    static final String ENTRA = "https://login.microsoftonline.com/" + TENANT + "/v2.0";
    static final String GOOGLE = "https://accounts.google.com";
    private static final String ALICE_OID = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee";
    private static final String SECRET = "viewer-secret";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private Iam bus;
    @Autowired
    private ExternalIdentities identities;
    @Autowired
    @Qualifier(JDBC_TEMPLATE_IAM)
    private JdbcTemplate jdbc;

    private record Reply(int status, JsonNode body) {
    }

    @AfterEach
    void forget() {
        jdbc.update("delete from external_identities where realm = 'people'");
    }

    @Test
    void entraOidsOnly() throws Exception {
        OAuthCalls calls = new OAuthCalls(mvc, json);
        String alice = signIn(ENTRA, "alice-upstream", Map.of("oid", ALICE_OID, "tid", TENANT));
        String gina = signIn(GOOGLE, "gina-google", Map.of("oid", ALICE_OID));
        String malformed = signIn(ENTRA, "mallory-upstream", Map.of("oid", "not-a-guid", "tid", TENANT));
        String token = calls.token("people", "identities", SECRET).token();

        Reply aliceReply = fetch("people", alice, token);
        assertEquals(200, aliceReply.status());
        JsonNode only = only(aliceReply);
        assertEquals(Set.of("provider", "issuer", "tenant", "oid"), new HashSet<>(only.propertyNames()));
        assertEquals("entra", only.get("provider").asString());
        assertEquals(ENTRA, only.get("issuer").asString());
        assertEquals(TENANT, only.get("tenant").asString());
        assertEquals(ALICE_OID, only.get("oid").asString());
        assertTrue(fetch("people", gina, token).body().isEmpty());
        assertTrue(fetch("people", malformed, token).body().isEmpty());
        assertTrue(fetch("people", "nobody", token).body().isEmpty());

        Reply withoutScope = fetch("people", alice, calls.token("people", "groups", SECRET).token());
        assertEquals(403, withoutScope.status());
        assertEquals("insufficient_scope", withoutScope.body().get("error").asString());
        Reply elsewhere = fetch("people", alice, calls.token("others", "identities", SECRET).token());
        assertEquals(401, elsewhere.status());
        assertEquals("invalid_token", elsewhere.body().get("error").asString());
        assertTrue(fetch("others", alice, calls.token("others", "identities", SECRET).token()).body().isEmpty());

        Iam.Reply overBus = bus.call("people", "identities", Iam.bearer(token), Map.of("subject", alice));
        assertEquals(200, overBus.status());
        assertEquals(aliceReply.body(), overBus.body());
        assertEquals(403, bus.call("people", "identities",
                Iam.bearer(calls.token("people", "groups", SECRET).token()), Map.of("subject", alice)).status());
    }

    @Test
    void aSubjectIsNamedOnceAndTheReplyNeverEchoesIt() throws Exception {
        OAuthCalls calls = new OAuthCalls(mvc, json);
        String token = calls.token("people", "identities", SECRET).token();
        for (String query : List.of("", "?subject=", "?subject=a&subject=b")) {
            MvcResult result = mvc.perform(get("/realms/people/identities" + query)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)).andReturn();
            assertEquals(400, result.getResponse().getStatus(), query);
            String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertEquals("invalid_request", json.readTree(body).get("error").asString());
            assertFalse(body.contains("subject=a"));
        }
        // The scope is checked before the query, so a caller without it learns nothing from a malformed one.
        MvcResult unscoped = mvc.perform(get("/realms/people/identities").header(HttpHeaders.AUTHORIZATION,
                "Bearer " + calls.token("people", "groups", SECRET).token())).andReturn();
        assertEquals(403, unscoped.getResponse().getStatus());
    }

    private String signIn(String issuer, String upstream, Map<String, Object> claims) {
        var all = new java.util.HashMap<String, Object>(claims);
        all.put("groups", List.of());
        return identities.resolve("people", URI.create(issuer), upstream, all).subject();
    }

    private Reply fetch(String realm, String subject, String token) throws Exception {
        MvcResult result = mvc.perform(get("/realms/" + realm + "/identities").queryParam("subject", subject)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)).andReturn();
        return new Reply(result.getResponse().getStatus(),
                json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8)));
    }

    private static JsonNode only(Reply reply) {
        assertTrue(reply.body().isArray());
        assertEquals(1, reply.body().size());
        return reply.body().get(0);
    }
}
