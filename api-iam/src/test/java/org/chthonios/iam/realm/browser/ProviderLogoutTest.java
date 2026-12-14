package org.chthonios.iam.realm.browser;

import com.sun.net.httpserver.HttpServer;
import org.chthonios.iam.realm.user.ExternalIdentities;
import org.chthonios.iam.realm.user.ProviderAdmission;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.TestSocketUtils;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "chthonios.service.iam.api.path=",
        "spring.ldap.embedded.port=0",
        "chthonios.service.iam.realms.default.providers.work.client-id=iam",
        "chthonios.service.iam.realms.default.providers.work.groups-from=claim",
        "chthonios.service.iam.realms.default.providers.work.admission.allow-all=true"
})
@DirtiesContext
@ActiveProfiles(PROFILE_IN_MEMORY)
class ProviderLogoutTest {
    private static final AtomicInteger requests = new AtomicInteger();
    private static HttpServer server;
    private static URI issuer;
    @LocalServerPort int port;

    @DynamicPropertySource
    static void localIssuer(DynamicPropertyRegistry properties) throws Exception {
        int port = TestSocketUtils.findAvailableTcpPort();
        properties.add("server.port", () -> port);
        properties.add("chthonios.service.iam.base-url", () -> "http://localhost:" + port);
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                requests.incrementAndGet();
                exchange.sendResponseHeaders(503, -1);
            }
        });
        server.start();
        issuer = URI.create("http://localhost:" + server.getAddress().getPort());
        properties.add("chthonios.service.iam.realms.default.providers.work.issuer-uri", issuer::toString);
    }

    @AfterAll
    static void stop() {
        server.stop(0);
    }

    @Test
    void logoutStaysLocalByDefault(@Autowired ExternalIdentities identities, @Autowired ProviderAdmission admission,
                                   @Autowired SessionStore sessions) throws Exception {
        var user = identities.resolve("default", issuer, "one", Map.of("groups", List.of("staff")));
        String handle = sessions.open("default", user.subject(), false, admission.check(user));
        String root = "http://localhost:" + port + "/realms/default";
        String cookie = "iam-default=" + handle;
        try (var client = HttpClient.newHttpClient()) {
            var account = client.send(HttpRequest.newBuilder(URI.create(root + "/login")).header("Cookie", cookie)
                    .build(), HttpResponse.BodyHandlers.ofString());
            var token = Pattern.compile("name=\"_csrf\" value=\"([^\"]+)\"").matcher(account.body());
            assertTrue(token.find());
            var form = account.headers().allValues("Set-Cookie").stream().filter(c -> c.startsWith("form-"))
                    .findFirst().orElseThrow().split(";", 2)[0];
            var logout = client.send(HttpRequest.newBuilder(URI.create(root + "/logout"))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .header("Cookie", cookie + "; " + form)
                    .POST(HttpRequest.BodyPublishers.ofString("_csrf=" + token.group(1))).build(),
                    HttpResponse.BodyHandlers.discarding());
            assertEquals(303, logout.statusCode());
            assertEquals("/realms/default/signed-out", logout.headers().firstValue("Location").orElseThrow());
            assertTrue(sessions.resolve("default", handle, false).isEmpty());
            var page = client.send(HttpRequest.newBuilder(URI.create(root + "/signed-out")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, page.statusCode());
            assertTrue(page.headers().firstValue("Location").isEmpty());
            assertTrue(page.body().contains("Sign in again"));
            assertEquals(0, requests.get());
        }
    }
}
