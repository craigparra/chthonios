package org.chthonios.deployment;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Base64;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What each caller may do with the roles that every bundle starts with. */
@SpringBootTest(classes = Application.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "CHTHONIOS_WRITERS=svc-writer",
        "chthonios.service.iam.realms.default.users[0].username=svc-writer",
        "chthonios.service.iam.realms.default.users[0].password={bcrypt}$2y$04$DPko20UgPAy4v0MuPS3hd.Y9h7gqLxYfRlNO86q.v9RYo2oNS8O5m",
        "chthonios.service.iam.realms.default.users[0].service-account=true",
        "chthonios.service.iam.realms.default.users[1].username=svc-plain",
        "chthonios.service.iam.realms.default.users[1].password={bcrypt}$2y$04$uVy0Dqy/tatf7asQqPCM6uyHyUdJ6V.6TyKSTARPqc.3rX5olIGUW",
        "chthonios.service.iam.realms.default.users[1].service-account=true"
})
@ActiveProfiles("standalone")
class RolesTest {

    private static final String PASSPHRASE = "test-passphrase";
    private static final String IAC = "https://service-iac-v1.dev.chthonios.org";
    private static final String RESOURCE = """
            {"apiVersion":"iac.chthonios.org/v1","kind":"Resource","metadata":{"name":"%s"},"spec":{"a":1}}""";
    private static final String ROUTE = """
            {"apiVersion":"iac.chthonios.org/v1","kind":"Route","metadata":{"name":"%s"},
             "spec":{"id":"%1$s","dsl":"yaml","definition":[]}}""";
    private static final String ROLE = """
            {"apiVersion":"rbac.chthonios.org/v1","kind":"Role","metadata":{"name":"%s"},
             "spec":{"rules":[{"apiGroups":["*"],"resources":["*"],"verbs":["*"]}]}}""";
    private static final String EXPRESSION = """
            {"apiVersion":"iac.chthonios.org/v1","kind":"Expression","metadata":{"name":"%s"},
             "spec":{"language":"groovy","expression":"6*7"}}""";
    private static final String KIND = """
            {"apiVersion":"iac.chthonios.org/v1","kind":"CustomResourceDefinition","metadata":{"name":"%s.example.org"},
             "spec":{"group":"example.org","names":{"kind":"Thing","plural":"things"},"scope":"Namespaced",
             "versions":[{"name":"v1","served":true,"storage":true,"schema":{"openAPIV3Schema":{"type":"object"}}}]}}""";

    private final HttpClient http = HttpClient.newHttpClient();

    @Autowired
    private ObjectMapper json;

    @Value("${local.server.port}")
    private int port;

    @Test
    void anonymousReadsOnlyThePublicKinds() throws Exception {
        assertTrue(items("Namespace") > 0);
        assertTrue(items("ResourceSchema") > 0);
        for (var kind : new String[]{"Cryptograph", "Role", "RoleBinding", "Route", "Event"}) {
            assertEquals(0, items(kind), kind);
        }
        assertEquals(401, send("GET", "/iac/namespaces/default/Cryptograph/chthonios", null).statusCode());
    }

    @Test
    void anonymousWritesNothing() throws Exception {
        assertEquals(401, create(RESOURCE, "anon").statusCode());
        assertEquals(401, send("POST", "/iac/resources?dryRun=true", RESOURCE.formatted("anon")).statusCode());
        assertEquals(401, create(ROUTE, "anon").statusCode());
        for (var verb : new String[]{"annotations", "labels", "transform"}) {
            assertEquals(401, send("POST", "/iac/namespaces/default/Cryptograph/chthonios/-/" + verb + "?dryRun=true",
                    "{}").statusCode(), verb);
        }

        assertEquals(200, create(RESOURCE, "kept", "x-chth-iam-passphrase", PASSPHRASE).statusCode());
        for (var request : new String[]{"DELETE /iac/namespaces/default/Resource/kept",
                "DELETE /iac/namespaces/default/Resource", "DELETE /iac/namespaces/default"}) {
            var parts = request.split(" ");
            assertTrue(send(parts[0], parts[1], null).statusCode() >= 400, request);
        }
        assertEquals(200, send("GET", "/iac/namespaces/default/Resource/kept", null).statusCode());
    }

    @Test
    void hiddenKindsLookTheSameWhetherOrNotTheyHoldAnything() throws Exception {
        assertEquals(200, create(ROUTE, "hidden-route", "x-chth-iam-passphrase", PASSPHRASE).statusCode());

        for (var path : new String[]{"Cryptograph?limit=0", "Role?limit=0", "Route?limit=0", "Route/hidden-route?limit=0",
                "Route?limit=0&where=name%20like%20hidden%25"}) {
            var metadata = json.readTree(send("GET", "/iac/kinds/" + path, null).body()).path("metadata");
            assertEquals(0, metadata.path("count").asInt(-1), path);
            assertFalse(metadata.path("continue").asBoolean(true), path);
        }
        for (var kind : new String[]{"Route", "RuleSet"}) { // one holds something, the other nothing
            assertEquals(401, send("GET", "/iac/namespaces/default/" + kind, null).statusCode(), kind);
        }
        for (var name : new String[]{"hidden-route", "no-such-route"}) {
            assertEquals(401, send("POST", "/iac/namespaces/default/Route/" + name + "/-/resources",
                    RESOURCE.formatted("child")).statusCode(), name);
        }
    }

    @Test
    void aMixedListingCountsOnlyWhatTheCallerMaySee() throws Exception {
        for (var body : new String[]{ROUTE, RESOURCE}) {
            assertEquals(200, create(body.replace("\"metadata\":{", "\"metadata\":{\"namespace\":\"mixed\","), "in-mixed",
                    "x-chth-iam-passphrase", PASSPHRASE).statusCode());
        }
        for (var limit : new int[]{0, 1, 10}) {
            var list = json.readTree(send("GET", "/iac/namespaces/mixed/-/resources?limit=" + limit, null).body());
            assertEquals(1, list.path("metadata").path("count").asInt(-1), list.toString());
            assertEquals(Math.min(limit, 1), list.path("spec").path("items").size(), list.toString());
        }
        var all = json.readTree(send("GET", "/iac/namespaces/mixed/-/resources?limit=10", null,
                "x-chth-iam-passphrase", PASSPHRASE).body());
        assertEquals(2, all.path("metadata").path("count").asInt(-1), all.toString());
    }

    @Test
    void aRefusalDoesNotSayWhetherTheNameExists() throws Exception {
        assertEquals(200, create(ROUTE, "taken", "x-chth-iam-passphrase", PASSPHRASE).statusCode());
        assertEquals(create(ROUTE, "taken", "x-chth-iam-passphrase", "wrong").body(),
                create(ROUTE, "free", "x-chth-iam-passphrase", "wrong").body().replace("free", "taken"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Resource/kept/get", "Resource/kept/list", "ResourceSchema/resource/get"})
    void readingIsNotAVerbToRun(String path) throws Exception {
        assertEquals(200, create(RESOURCE, "kept", "x-chth-iam-passphrase", PASSPHRASE).statusCode());
        assertEquals(400, send("POST", "/iac/namespaces/default/" + path, "{}").statusCode());
    }

    @Test
    void aWritersTokenStandsOnItsOwn() throws Exception {
        // A wrong passphrase adds nothing and takes nothing away.
        var token = "Bearer " + token("svc-writer", "writer-test-password");
        assertEquals(200, create(RESOURCE, "both", "Authorization", token, "x-chth-iam-passphrase", "wrong").statusCode());
        assertEquals(403, create(ROUTE, "both", "Authorization", token, "x-chth-iam-passphrase", "wrong").statusCode());
    }

    @ParameterizedTest
    @ValueSource(strings = {"o", "output", "outputTransformer", "f", "fieldSelector"})
    void nobodyRunsCodeByReading(String parameter) throws Exception {
        for (var path : new String[]{"/iac/kinds/Namespace", "/iac/namespaces/default/-/resources",
                "/iac/kinds/Namespace/default"}) {
            for (var passphrase : new String[]{"", PASSPHRASE}) {
                var query = "?" + parameter + "=" + URLEncoder.encode("groovy([answer: 6*7])", UTF_8);
                var response = passphrase.isEmpty() ? send("GET", path + query, null)
                        : send("GET", path + query, null, "x-chth-iam-passphrase", passphrase);
                assertEquals(400, response.statusCode(), path);
                assertFalse(response.body().contains("42"), response.body());
            }
        }
    }

    @Test
    void aWriterWritesOnlyData() throws Exception {
        var token = "Bearer " + token("svc-writer", "writer-test-password");
        assertEquals(200, create(RESOURCE, "from-writer", "Authorization", token).statusCode());
        for (var body : new String[]{ROUTE, ROLE, EXPRESSION, KIND}) {
            assertEquals(403, create(body, "from-writer", "Authorization", token).statusCode(), body);
        }
    }

    @Test
    void anAccountOutsideWritersOnlyReads() throws Exception {
        var token = "Bearer " + token("svc-plain", "plain-test-password");
        assertEquals(200, send("GET", "/iac/kinds/Namespace", null, "Authorization", token).statusCode());
        assertEquals(403, create(RESOURCE, "from-plain", "Authorization", token).statusCode());
    }

    @ParameterizedTest
    @CsvSource({"test-passphrase, 200", "wrong, 403", "changeit, 403"})
    void onlyTheRightPassphraseDoesAnything(String passphrase, int expected) throws Exception {
        assertEquals(expected, create(ROUTE, "by-passphrase", "x-chth-iam-passphrase", passphrase).statusCode());
        assertEquals(expected, create(RESOURCE, "by-passphrase", "x-chth-iam-passphrase", passphrase).statusCode());
    }

    private int items(String kind) throws Exception {
        var response = send("GET", "/iac/kinds/" + kind, null);
        assertEquals(200, response.statusCode(), kind);
        return json.readTree(response.body()).path("spec").path("items").size();
    }

    private String token(String user, String password) throws Exception {
        var basic = Base64.getEncoder().encodeToString((user + ":" + password).getBytes(UTF_8));
        var request = HttpRequest.newBuilder(uri("/iam/realms/default/oauth2/token"))
                .header("Authorization", "Basic " + basic)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(
                        "grant_type=client_credentials&resource=" + URLEncoder.encode(IAC, UTF_8))).build();
        var response = http.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode(), response.body());
        return json.readTree(response.body()).path("access_token").asString();
    }

    private HttpResponse<String> create(String body, String name, String... headers) throws Exception {
        return send("POST", "/iac/resources", body.formatted(name), headers);
    }

    private HttpResponse<String> send(String method, String path, String body, String... headers) throws Exception {
        var request = HttpRequest.newBuilder(uri(path)).header("Accept", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (body != null) request.header("Content-Type", "application/json");
        if (headers.length > 0) request.headers(headers);
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }
}
