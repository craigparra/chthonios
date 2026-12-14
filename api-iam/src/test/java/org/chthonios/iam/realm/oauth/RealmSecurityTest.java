package org.chthonios.iam.realm.oauth;

import ch.qos.logback.classic.Level;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.TestSocketUtils;
import org.springframework.web.servlet.mvc.support.DefaultHandlerExceptionResolver;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.chthonios.iam.realm.oauth.OAuthCalls.basic;
import static org.chthonios.iam.realm.oauth.OAuthCalls.claims;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Checks the endpoints on a real server, under the path prefix the monolith uses. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "chthonios.service.iam.api.path=iam",
        "chthonios.service.iam.realms.default.interactive.clients[0].id=third-party",
        "chthonios.service.iam.realms.default.interactive.clients[0].grants=authorization_code",
        "chthonios.service.iam.realms.default.interactive.clients[0].redirect-uris=https://example.org/login",
        "chthonios.service.iam.realms.default.interactive.clients[0].resources=https://compute.example.org",
        "chthonios.service.iam.realms.default.interactive.clients[0].scopes=iac:read",
        "chthonios.service.iam.realms.default.interactive.clients[1].id=filebob",
        "chthonios.service.iam.realms.default.interactive.clients[1].grants=urn:ietf:params:oauth:grant-type:device_code",
        "chthonios.service.iam.realms.default.interactive.clients[1].resources=https://compute.example.org",
        "chthonios.service.iam.realms.default.interactive.clients[1].scopes=iac:read",
        "chthonios.service.iam.realms.staff.interactive.device-enabled=false"
})
@ActiveProfiles({PROFILE_IN_MEMORY, "realms"})
@DirtiesContext
class RealmSecurityTest {

    @Autowired
    private InteractiveClients clients;

    @Test
    void browserPagesAreIndependentOfBasicAndScopedToTheRealm() throws Exception {
        String root = "/iam/realms/default";
        var form = send(root + "/login", basic("bob", "bobspassword"), null);
        assertEquals(200, form.statusCode(), form::body);
        assertTrue(form.body().contains("action=\"" + root + "/login\""));
        assertTrue(form.body().contains("autocomplete=\"current-password\""));
        assertFalse(form.body().contains("<script"));
        assertFalse(form.headers().allValues("Set-Cookie").stream().anyMatch(c -> c.contains("JSESSIONID")));
        assertTrue(form.headers().firstValue("Cache-Control").orElseThrow().contains("no-store"));
        assertEquals("DENY", form.headers().firstValue("X-Frame-Options").orElseThrow());
        assertEquals("no-referrer", form.headers().firstValue("Referrer-Policy").orElseThrow());
        assertTrue(form.headers().firstValue("Content-Security-Policy").orElseThrow().contains("default-src 'none'"));
        for (String asset : List.of("/assets/login.css", "/assets/tentacles.jpeg")) {
            assertTrue(form.body().contains(root + asset));
            assertEquals(200, send(root + asset, null, null).statusCode());
        }
    }

    @Test
    void publicDoesNotMeanMissingSecret() throws Exception {
        var browser = clients.find("default", "iac-browser-compute").orElseThrow();
        assertTrue(browser.getClientSettings().isRequireProofKey());
        assertFalse(browser.getClientSettings().isRequireAuthorizationConsent());
        assertEquals(Set.of("https://compute.example.org/iac/login/callback"), browser.getRedirectUris());
        assertEquals(Set.of("https://compute.example.org"), InteractiveClients.resources(browser));
        assertEquals(Set.of(ClientAuthenticationMethod.NONE), browser.getClientAuthenticationMethods());
        assertEquals(Set.of(AuthorizationGrantType.AUTHORIZATION_CODE), browser.getAuthorizationGrantTypes());
        assertTrue(clients.requiresConsent("default", "third-party"));
        assertEquals(Set.of("iac:read"), clients.find("default", "third-party").orElseThrow().getScopes());
        assertTrue(clients.find("staff", "iac-browser-compute").isEmpty());
        assertTrue(clients.find("staff", "chth-cli").isEmpty());
        assertEquals(Set.of(AuthorizationGrantType.DEVICE_CODE, AuthorizationGrantType.REFRESH_TOKEN),
                clients.find("default", "chth-cli").orElseThrow().getAuthorizationGrantTypes());
        assertEquals(401, send("/iam/realms/default/oauth2/token", null,
                "grant_type=client_credentials&client_id=iac").statusCode());
    }

    @Test
    void publicClientCannotUseMatchingAccountPassword() throws Exception {
        String endpoint = "/iam/realms/default/oauth2/";
        String credentials = basic("filebob", "filepass");
        assertEquals(401, send(endpoint + "token", credentials, "grant_type=client_credentials").statusCode());
        assertEquals(401, send(endpoint + "token", basic("FileBob", "filepass"),
                "grant_type=client_credentials").statusCode());
        assertEquals(401, send(endpoint + "introspect", credentials, "token=x").statusCode());
        assertEquals(401, send(endpoint + "token", credentials,
                "grant_type=urn:ietf:params:oauth:grant-type:token-exchange").statusCode());
    }

    @DynamicPropertySource
    static void localIssuer(DynamicPropertyRegistry properties) {
        int port = TestSocketUtils.findAvailableTcpPort();
        properties.add("server.port", () -> port);
        properties.add("chthonios.service.iam.base-url", () -> "http://localhost:" + port + "/iam");
    }

    @LocalServerPort
    private int port;
    @Autowired
    private ObjectMapper json;

    private HttpResponse<String> send(String path, String authorization, String form, String... headers)
            throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        if (headers.length > 0) {
            request.headers(headers);
        }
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
        assertEquals("http://localhost:" + port + "/iam/realms/default/oauth2/token",
                json.readTree(discovery.body()).get("token_endpoint").asString());
    }

    @Test
    void answersAboutTheBearerOfAToken() throws Exception {
        var token = send("/iam/realms/default/oauth2/token", basic("bob", "bobspassword"),
                "grant_type=client_credentials");
        String bearer = "Bearer " + json.readTree(token.body()).get("access_token").asString();

        var groups = send("/iam/realms/default/groups?subject=Bob", bearer, null);
        assertEquals(200, groups.statusCode(), groups::body);
        assertEquals("bob", json.readTree(groups.body()).get("subject").asString());
        assertEquals("bob", json.readTree(send("/iam/realms/default/userinfo", bearer, null).body()).get("sub")
                .asString());

        for (String path : List.of("/iam/realms/default/groups", "/iam/realms/default/userinfo")) {
            for (String authorization : Arrays.asList(null, "Bearer junk")) {
                var refused = send(path, authorization, null);
                assertEquals(401, refused.statusCode());
                assertEquals(List.of("Bearer"), refused.headers().allValues("WWW-Authenticate"));
                assertEquals("invalid_token", json.readTree(refused.body()).get("error").asString());
            }
        }
    }

    @Test
    void aBadPasswordOrBearerTokenIsRefused() throws Exception {
        for (String authorization : List.of(basic("bob", "wrong"), basic("nobody", "x"), basic("viewer", "wrong"))) {
            assertEquals(401, send("/iam/realms/default/oauth2/token", authorization,
                    "grant_type=client_credentials").statusCode());
        }
        assertEquals(401, send("/iam/realms/default/groups", "Bearer junk", null).statusCode());
    }

    @Test
    void aRefusalBySpringMvcIsOursToWrite() throws Exception {
        var token = send("/iam/realms/default/oauth2/token", basic("bob", "bobspassword"),
                "grant_type=client_credentials");
        String bearer = "Bearer " + json.readTree(token.body()).get("access_token").asString();
        try (CapturedLog ignored = new CapturedLog(DefaultHandlerExceptionResolver.class)) {
            var refused = send("/iam/realms/default/groups", bearer, null, "Accept", "application/xml");
            assertEquals(406, refused.statusCode());
            assertEquals(Set.of("error", "error_description"),
                    Set.copyOf(json.readTree(refused.body()).propertyNames()));
            assertEquals("invalid_request", json.readTree(refused.body()).get("error").asString());
        }
    }

    @Test
    void browserRejectsOtherPortsOnTheSameDevelopmentHost() throws Exception {
        for (String host : List.of("localhost", "localhost:1")) {
            try (Socket socket = new Socket("localhost", port)) {
                socket.getOutputStream().write(("GET /iam/realms/default/login HTTP/1.1\r\n"
                        + "Host: " + host + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                String reply = new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                assertTrue(reply.startsWith("HTTP/1.1 400"));
                assertFalse(reply.contains("Set-Cookie"));
            }
        }
    }

    @Test
    void aQueryTheServerCannotReadIsA400() throws Exception {
        try (CapturedLog log = CapturedLog.ofFailures(); CapturedLog reasons = new CapturedLog(RealmContextFilter.class);
             Socket socket = new Socket("localhost", port)) {
            // Java's client refuses to send this address.
            socket.getOutputStream().write(("GET /iam/realms/default/groups?subject=%ZZ HTTP/1.1\r\n"
                    + "Host: localhost\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            String reply = new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(reply.startsWith("HTTP/1.1 400"), reply);
            assertTrue(reply.contains("\"error\":\"invalid_request\""), reply);
            assertEquals(List.of(), log.all());
            assertEquals(1, reasons.all().size());
            assertEquals(1, reasons.at(Level.DEBUG).size());
            assertTrue(reasons.all().getFirst().matches(".*'default'.*\\.[A-Za-z]+Exception"), reasons.all().getFirst());
        }
    }

    @Test
    void namesWithSpacesAndOtherLettersWorkInAPath() throws Exception {
        var token = send("/iam/realms/staff/oauth2/token", basic("head", "filepass"),
                "grant_type=client_credentials&resource=" + OAuthCalls.IAM);
        String bearer = "Bearer " + json.readTree(token.body()).get("access_token").asString();
        String path = "/iam/realms/staff/admin/users/J%C3%BCrgen%20M%C3%BCller";
        for (String[] step : new String[][]{{"PUT", "201"}, {"GET", "200"}, {"DELETE", "204"}, {"GET", "404"}}) {
            HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                    .header("Authorization", bearer).header("Content-Type", "application/json")
                    .method(step[0], step[0].equals("PUT") ? BodyPublishers.ofString("{}") : BodyPublishers.noBody())
                    .build();
            try (HttpClient client = HttpClient.newHttpClient()) {
                var reply = client.send(request, BodyHandlers.ofString());
                assertEquals(step[1], String.valueOf(reply.statusCode()), reply::body);
                if (reply.statusCode() < 204) {
                    assertEquals("Jürgen Müller", json.readTree(reply.body()).get("username").asString());
                }
            }
        }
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
                "/iam/realms/default/groups/x", "/iam/realms/default/oauth2/token"}) {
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
