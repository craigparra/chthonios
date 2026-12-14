package org.chthonios.core.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.chthonios.core.api.AbstractApi;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.core.sdk.Iam;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.chthonios.core.bus.Headers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.http.HttpHeaders.AUTHORIZATION;
import static org.springframework.http.HttpHeaders.WWW_AUTHENTICATE;

/** Exercises both sign-in settings over HTTP, with one server thread and only IAM replaced. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"server.tomcat.threads.max=1", "server.tomcat.threads.min-spare=1",
                "logging.level.org.chthonios=TRACE", "chthonios.service.iam.api.auth.realm=default"})
@ExtendWith(OutputCaptureExtension.class)
class ServiceChainsTest {
    private static final String PASSWORD = "private%+:ü";
    private static final String BASIC = basicHeader(PASSWORD);
    private static final String BASIC_CHALLENGE = "Basic realm=\"default\"";
    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort int port;
    @MockitoBean YAMLFactory yaml;

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @EnableWebSecurity
    @Import(Probe.class)
    static class Server {
        private final Directory iam = new Directory();
        private final TokenChecker checker = new TokenChecker(iam,
                new TrustedRealms("https://example.org", List.of("default")), "service", "svc", "private-client");

        @Bean
        SecurityFilterChain enabled(HttpSecurity http) throws Exception {
            return ServiceChains.build(http, "enabled", checker, new BasicSignIn(iam, checker, "default", "service"));
        }

        @Bean
        SecurityFilterChain disabled(HttpSecurity http) throws Exception {
            return ServiceChains.build(http, "/disabled/", checker, null);
        }
    }

    private static class Directory extends Iam {
        private volatile String tokenRequestId;

        /** Only the original Basic header and the exact short-lived grant can succeed. */
        @Override
        public Reply call(String realm, String operation, String authorization, Map<String, ?> parameters)
                throws IOException {
            assertEquals("default", realm);
            if ("token".equals(operation)) {
                tokenRequestId = ThreadLocalState.getCorrelationId();
                assertEquals(Map.of("grant_type", "client_credentials", "resource", "service", "token_lifetime", "10"),
                        parameters);
                if (basicHeader("offline").equals(authorization)) {
                    ThreadLocalState.putCorrelationId("must-be-cleared");
                    throw new IOException(authorization);
                }
                if (basicHeader("malformed").equals(authorization)) {
                    return new Reply(200, JSON.createObjectNode().put("access_token", "pat-short-lived"));
                }
                if (basicHeader("wrong-target").equals(authorization)) {
                    return new Reply(400, JSON.createObjectNode().put("error", "invalid_target"));
                }
                if (!BASIC.equals(authorization)) {
                    return new Reply(401, null);
                }
                return new Reply(200, JSON.createObjectNode().put("access_token", "pat-short-lived")
                        .put("token_type", "Bearer").put("expires_in", 10));
            }
            assertEquals("introspect", operation);
            String token = (String) parameters.get("token");
            if ("pat-offline".equals(token)) {
                throw new IOException(token);
            }
            boolean active = List.of("pat-bob", "pat-other", "pat-short-lived").contains(token);
            return new Reply(200, JSON.createObjectNode().put("active", active)
                    .put("sub", "pat-short-lived".equals(token) ? "alice" : "bob")
                    .put("aud", "pat-other".equals(token) ? "elsewhere" : "service")
                    .put("exp", System.currentTimeMillis() / 1000 + 10));
        }
    }

    @RestController
    static class Probe extends AbstractApi {
        @Override protected String getAudience() { return "service"; }
        @Override protected boolean offersBasic() { return true; }

        @RequestMapping({"/enabled/**", "/disabled/**"})
        String caller(HttpServletRequest request, HttpServletResponse response) throws Exception {
            response.setHeader("Worker", Long.toString(Thread.currentThread().threadId()));
            var headers = getHeaders(request);
            assertFalse(headers.keySet().stream().anyMatch(key -> key.startsWith("x-chth-iam-auth-")));
            return withRequestContext(response, headers, () -> {
                if (request.getRequestURI().endsWith("/fail")) {
                    throw new UnauthorisedAccessException("Refused");
                }
                var state = ThreadLocalState.headers.get();
                if (!state.containsKey(IAM_AUTH_DETAILS)) {
                    assertNull(state.get(IAM_AUTH_SUBJECT));
                    return "anonymous";
                }
                var details = JSON.readValue(state.get(IAM_AUTH_DETAILS), AuthenticationDetails.class);
                assertEquals(details.name(), state.get(IAM_AUTH_SUBJECT));
                return details.name();
            });
        }
    }

    private static String basicHeader(String password) {
        return "Basic " + Base64.getEncoder().encodeToString(("alice:" + password).getBytes(StandardCharsets.UTF_8));
    }

    private HttpResponse<String> send(String path, String... headers) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        if (headers.length > 0) {
            request.headers(headers);
        }
        if (path.contains("?")) {
            request.header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString("access_token=ignored"));
        }
        try (var client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    private void refused(HttpResponse<String> reply, int status, String... challenges) {
        assertEquals(status, reply.statusCode());
        assertEquals(List.of(challenges), reply.headers().allValues(WWW_AUTHENTICATE));
        assertTrue(reply.headers().firstValue(CORRELATION_ID).isPresent());
        assertTrue(JSON.readTree(reply.body()).isString());
        assertTrue(reply.headers().firstValue("Set-Cookie").isEmpty());
    }

    @Test
    void anonymousRequestsPassThrough() throws Exception {
        var reply = send("/enabled/open?access_token=ignored");
        assertEquals(200, reply.statusCode());
        assertEquals("anonymous", reply.body());
        assertTrue(reply.headers().firstValue("Set-Cookie").isEmpty());
    }

    @Test
    void aBearerTokenSetsTheCaller() throws Exception {
        assertEquals("bob", send("/disabled/open", AUTHORIZATION, "Bearer pat-bob").body());
        assertEquals("bob", send("/enabled/open", IAM_TOKEN, "pat-bob", AUTHORIZATION, "Bearer wrong").body());
        assertEquals("bob", send("/enabled/open", IAM_TOKEN, "pat-bob", AUTHORIZATION, BASIC).body());
        refused(send("/enabled/open", IAM_TOKEN, "bad", AUTHORIZATION, "Bearer pat-bob"), 401,
                "Bearer", BASIC_CHALLENGE);
    }

    @Test
    void aBadTokenIsA401EvenOnAnOpenResource() throws Exception {
        var reply = send("/enabled/open", AUTHORIZATION, "Bearer wrong", CORRELATION_ID, "from-client");
        refused(reply, 401, "Bearer", BASIC_CHALLENGE);
        assertEquals("from-client", reply.headers().firstValue(CORRELATION_ID).orElseThrow());
        refused(send("/disabled/open", IAM_TOKEN, "bad"), 401, "Bearer");
    }

    @Test
    void htmlAcceptDoesNotChangeExplicitAuthenticationErrors() throws Exception {
        var reply = send("/enabled/open", AUTHORIZATION, "Bearer wrong", "Accept", "text/html",
                "Cookie", "iac-iac=stale");
        refused(reply, 401, "Bearer", BASIC_CHALLENGE);
        assertTrue(reply.headers().firstValue("Location").isEmpty());
    }

    @Test
    void aWrongAudienceIsForbiddenWithoutABasicChallenge() throws Exception {
        refused(send("/enabled/open", IAM_TOKEN, "pat-other"), 403, "Bearer");
        refused(send("/enabled/open", AUTHORIZATION, basicHeader("wrong-target")), 403, "Bearer");
    }

    @Test
    void identityHeadersFromTheCallerAreIgnored() throws Exception {
        assertEquals("anonymous", send("/enabled/open", IAM_AUTH_DETAILS, "fake", IAM_AUTH_SUBJECT, "admin").body());
        var reply = send("/disabled/open", IAM_AUTH_DETAILS, "fake", IAM_AUTH_SUBJECT, "admin",
                "X-Chth-Iam-Auth-Roles", "root", IAM_TOKEN, "pat-bob");
        assertEquals("bob", reply.body());
        assertTrue(reply.headers().firstValue(IAM_AUTH_SUBJECT).isEmpty());
    }

    @Test
    void basicWorksWhenSwitchedOn(@Autowired Server server) throws Exception {
        var reply = send("/enabled/open", AUTHORIZATION, BASIC);
        assertEquals("alice", reply.body());
        assertEquals(reply.headers().firstValue(CORRELATION_ID).orElseThrow(), server.iam.tokenRequestId);
        refused(send("/enabled/open", AUTHORIZATION, basicHeader("bad")), 401, "Bearer", BASIC_CHALLENGE);
    }

    @Test
    void basicIsRefusedWithoutAChallengeWhenSwitchedOff() throws Exception {
        var reply = send("/disabled/open", AUTHORIZATION, BASIC);
        refused(reply, 401, "Bearer");
        UUID.fromString(reply.headers().firstValue(CORRELATION_ID).orElseThrow());
        refused(send("/disabled/open", IAM_TOKEN, "pat-bob", AUTHORIZATION, BASIC), 401, "Bearer");
    }

    @Test
    void anOutageIsA503OnBearerAndBasic() throws Exception {
        refused(send("/enabled/open", IAM_TOKEN, "pat-offline"), 503);
        refused(send("/enabled/open", AUTHORIZATION, basicHeader("offline")), 503);
        refused(send("/enabled/open", AUTHORIZATION, basicHeader("malformed")), 503);
    }

    @Test
    void nothingIsLeftOnTheThread() throws Exception {
        var first = send("/enabled/fail", IAM_TOKEN, "pat-bob");
        refused(first, 403, "Bearer");
        var next = send("/enabled/open");
        assertEquals(first.headers().firstValue("Worker").orElseThrow(),
                next.headers().firstValue("Worker").orElseThrow());
        assertEquals("anonymous", next.body());
        assertNotEquals(first.headers().firstValue(CORRELATION_ID), next.headers().firstValue(CORRELATION_ID));
    }

    @Test
    void noCredentialIsLogged(CapturedOutput output) throws Exception {
        var reply = send("/enabled/open", AUTHORIZATION, BASIC, IAM_AUTHORIZATION, "private-header");
        assertEquals("alice", reply.body());
        var offline = send("/enabled/open", AUTHORIZATION, basicHeader("offline"));
        refused(offline, 503);
        var invalid = send("/enabled/open", AUTHORIZATION, "Bearer pat-offline");
        refused(invalid, 503);
        for (String value : List.of(PASSWORD, BASIC, basicHeader("offline"), "pat-short-lived", "pat-offline",
                "private-header", "private-client")) {
            assertFalse(output.getAll().contains(value));
            for (var response : List.of(reply, offline, invalid)) {
                assertFalse(response.headers().toString().contains(value));
                assertFalse(response.body().contains(value));
            }
        }
    }
}
