package org.chthonios.iam.realm.oauth;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;

import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.chthonios.iam.realm.oauth.OAuthCalls.basic;
import static org.chthonios.iam.realm.oauth.OAuthCalls.claims;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Checks the endpoints on a real server, under the path prefix the monolith uses. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = "chthonios.service.iam.api.path=iam")
@ActiveProfiles({PROFILE_IN_MEMORY, "realms"})
@DirtiesContext
class RealmSecurityTest {

    @LocalServerPort
    private int port;
    @Autowired
    private ObjectMapper json;

    private HttpResponse<String> send(String path, String authorization, String form) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        if (form != null) {
            request.header("Content-Type", "application/x-www-form-urlencoded").POST(BodyPublishers.ofString(form));
        }
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request.build(), BodyHandlers.ofString());
        }
    }

    @Test
    void servesTheRealmsUnderTheApiPath() throws Exception {
        var token = send("/iam/realms/default/oauth2/token", basic("svc-file", "50%+off"),
                "grant_type=client_credentials&scope=iac%3Aread");
        assertEquals(200, token.statusCode(), token::body);
        JsonNode reply = json.readTree(token.body());
        assertEquals("svc-file", claims(reply.get("access_token").asString()).get("sub"));
        assertEquals("iac:read", reply.get("scope").asString());

        var form = send("/iam/realms/default/oauth2/token", null,
                "grant_type=client_credentials&client_id=svc-file&client_secret=50%25%2Boff");
        assertEquals(200, form.statusCode(), form::body);

        var discovery = send("/iam/realms/default/.well-known/openid-configuration", null, null);
        assertEquals("http://localhost:8080/iam/realms/default/oauth2/token",
                json.readTree(discovery.body()).get("token_endpoint").asString());
    }

    @ParameterizedTest
    @CsvSource({"'',/realms", "' ',/realms", "/,/realms", "//,/realms", "iam,/iam/realms", "/iam,/iam/realms",
            "iam/,/iam/realms", "/iam/,/iam/realms", "' /a/b/ ',/a/b/realms"})
    void theApiPathMayBeWrittenWithOrWithoutSlashes(String apiPath, String root) {
        assertEquals(root, RealmSecurity.root(apiPath));
    }

    @Test
    void anythingElseUnderTheRealmsIsNotFoundWithoutAPrompt() throws Exception {
        for (String path : new String[]{"/iam/realms", "/iam/realms/default/oauth2/authorize", "/iam/realms/nope/x",
                "/iam/realms/default/userinfo", "/iam/realms/default/oauth2/token"}) {
            var reply = send(path, null, null);
            assertEquals(404, reply.statusCode(), path);
            assertEquals("not_found", json.readTree(reply.body()).get("error").asString());
            assertTrue(reply.headers().firstValue("WWW-Authenticate").isEmpty());
        }
        assertEquals(404, send("/realms/default/oauth2/jwks", null, null).statusCode());
    }

    @Test
    void credentialsInTheUrlAreRefused() throws Exception {
        assertEquals(400, send("/iam/realms/default/oauth2/token?client_id=bob&client_secret=bobspassword", null,
                "grant_type=client_credentials").statusCode());
    }
}
