package org.chthonios.iam.realm.browser;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.TestSocketUtils;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.regex.Pattern;

import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "chthonios.service.iam.api.path=",
        "chthonios.service.iam.realms.closed.interactive.remember-me=true",
        "chthonios.service.iam.realms.staff.interactive.enabled=false",
        "chthonios.service.iam.realms.default.users[0].username=bob",
        "chthonios.service.iam.realms.default.users[0].password={bcrypt}$2a$10$7hVuolZ56ZSJdRPRJEbrxeblduB/K9r/L7r.dl.XvNsKA6Fj/.XD6"
})
@ActiveProfiles({PROFILE_IN_MEMORY, "realms"})
@DirtiesContext
class LoginPagesTest {

    private static final String ROOT = "/realms/closed";
    private static final String LOGIN = ROOT + "/login";
    private static final String CREDENTIALS = "&username=filebob&password=filepass";
    private final CookieManager cookies = new CookieManager();
    private final HttpClient browser = HttpClient.newBuilder().cookieHandler(cookies).build();

    @DynamicPropertySource
    static void localIssuer(DynamicPropertyRegistry properties) {
        int port = TestSocketUtils.findAvailableTcpPort();
        properties.add("server.port", () -> port);
        properties.add("chthonios.service.iam.base-url", () -> "http://localhost:" + port);
    }

    @LocalServerPort
    int port;
    @Autowired
    SessionStore sessions;

    @AfterEach
    void close() {
        browser.close();
    }

    @Test
    void signInDoesNotEnablePasswordExchange() throws Exception {
        var missing = send(LOGIN, CREDENTIALS);
        assertEquals(403, missing.statusCode());
        assertTrue(missing.body().contains("role=\"alert\""));
        var form = send(LOGIN, null);
        assertTrue(form.body().contains("name=\"remember\""));
        var login = send(LOGIN, csrf(form) + CREDENTIALS + "&remember=true");
        assertEquals(303, login.statusCode(), login::body);
        assertEquals(LOGIN, header(login, "Location"));
        String session = session();
        assertTrue(sessions.resolve("closed", session, false).orElseThrow().remembered());
        String cookie = login.headers().allValues("Set-Cookie").stream()
                .filter(c -> c.startsWith("iam-closed=")).findFirst().orElseThrow();
        assertTrue(cookie.contains("Max-Age=") && cookie.contains("Path=" + ROOT)
                && cookie.contains("HttpOnly") && cookie.contains("SameSite=Lax"));
        assertFalse(cookie.contains("Domain="));
        assertEquals(401, send(ROOT + "/userinfo", null).statusCode());
        assertEquals(401, send(ROOT + "/oauth2/token",
                "grant_type=client_credentials&client_id=filebob&client_secret=filepass").statusCode());

        String otherBrowser = sessions.open("closed", "filebob", false);
        String otherRealm = sessions.open("default", "filebob", false);
        assertEquals(403, send(ROOT + "/logout", "all=true").statusCode());
        var account = send(LOGIN, null);
        assertTrue(account.body().contains("Sign out everywhere"));
        var logout = send(ROOT + "/logout", csrf(account) + "&all=true");
        assertEquals(303, logout.statusCode());
        assertTrue(sessions.resolve("closed", session, false).isEmpty());
        assertTrue(sessions.resolve("closed", otherBrowser, false).isEmpty());
        assertTrue(sessions.resolve("default", otherRealm, false).isPresent());
        assertEquals(ROOT + "/signed-out", header(logout, "Location"));
        var signedOut = send(ROOT + "/signed-out", null);
        assertEquals(200, signedOut.statusCode());
        assertTrue(signedOut.body().contains("href=\"" + LOGIN + "\""));
    }

    private String session() {
        return cookies.getCookieStore().getCookies().stream()
                .filter(c -> c.getName().equals("iam-closed")).findFirst().orElseThrow().getValue();
    }

    @Test
    void replacesPriorLoginAndOnlySignsOutCurrentBrowserByDefault() throws Exception {
        var reply = send(LOGIN, csrf(send(LOGIN, null)) + CREDENTIALS);
        assertEquals(303, reply.statusCode());
        String initial = session();
        assertFalse(sessions.resolve("closed", initial, false).orElseThrow().remembered());
        assertTrue(cookies.getCookieStore().getCookies().stream().noneMatch(c -> c.getName().startsWith("form-")));
        assertEquals(303, send(LOGIN, csrf(send(LOGIN, null)) + CREDENTIALS).statusCode());
        String current = session();
        assertNotEquals(initial, current);
        assertTrue(sessions.resolve("closed", initial, false).isEmpty());
        String other = sessions.open("closed", "filebob", false);
        assertEquals(303, send(ROOT + "/logout", csrf(send(LOGIN, null))).statusCode());
        assertTrue(sessions.resolve("closed", current, false).isEmpty());
        assertTrue(sessions.resolve("closed", other, false).isPresent());
    }

    @Test
    void rejectsMalformedReplayedAndCrossBrowserForms() throws Exception {
        String first = csrf(send(LOGIN, null));
        String second = csrf(send(LOGIN, null));
        assertEquals(400, send(LOGIN, second + CREDENTIALS + "&username=other").statusCode());
        assertEquals(400, send(LOGIN + "?password=secret", first + "&username=filebob").statusCode());
        String third = csrf(send(LOGIN, null));
        assertEquals(303, send(LOGIN, third + CREDENTIALS).statusCode());
        assertEquals(403, send(LOGIN, third + CREDENTIALS).statusCode());
        String logout = csrf(send(LOGIN, null));
        assertEquals(303, send(ROOT + "/logout", logout).statusCode());
        String stolen = csrf(send(LOGIN, null));
        cookies.getCookieStore().removeAll();
        assertEquals(403, send(LOGIN, stolen + CREDENTIALS).statusCode());
    }

    @Test
    void firstPasswordSourceWinsAndRepeatedFailuresAreLimited() throws Exception {
        String path = "/realms/default/login";
        for (int i = 0; i < 6; i++) {
            var form = send(path, null);
            assertFalse(form.body().contains("name=\"remember\""));
            var denied = send(path, csrf(form) + "&username=Bob&password=bobspassword");
            assertEquals(i < 5 ? 401 : 429, denied.statusCode());
            assertTrue(denied.body().contains("role=\"alert\""));
            assertFalse(denied.body().contains("bobspassword"));
        }
        assertEquals(429, send(path, csrf(send(path, null)) + "&username=bob&password=filepass").statusCode());
    }

    @Test
    void rejectsUnknownDisabledAndUnexpectedPaths() throws Exception {
        assertEquals(404, send("/realms/nope/login", null).statusCode());
        assertEquals(404, send("/realms/staff/login", null).statusCode());
        assertEquals(404, send(ROOT + "/logout", null).statusCode());
        assertEquals(404, send(ROOT + "/assets/other", null).statusCode());
        assertEquals(400, send(LOGIN, "username=" + "x".repeat(1 << 20)).statusCode());
    }

    private String csrf(HttpResponse<String> form) {
        assertEquals(200, form.statusCode(), form::body);
        var token = Pattern.compile("name=\"_csrf\" value=\"([^\"]+)\"").matcher(form.body());
        assertTrue(token.find(), form::body);
        return "_csrf=" + token.group(1);
    }

    private static String header(HttpResponse<?> response, String name) {
        return response.headers().firstValue(name).orElseThrow();
    }

    private HttpResponse<String> send(String path, String form) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        if (form != null) {
            request.header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(form));
        }
        return browser.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
