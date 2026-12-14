package org.chthonios.iac.api;

import jakarta.servlet.http.Cookie;
import org.apache.camel.CamelContext;
import org.apache.camel.spi.CamelEvent;
import org.apache.camel.support.EventNotifierSupport;
import org.chthonios.core.auth.TrustedRealms;
import org.chthonios.core.lang.RemoteException;
import org.chthonios.core.sdk.Iam;
import org.chthonios.iac.conf.IacApplication;
import org.springframework.web.method.HandlerMethod;
import tools.jackson.databind.ObjectMapper;
import org.chthonios.core.lang.InteractiveLoginRequiredException;
import org.chthonios.core.lang.InvalidCredentialException;
import org.chthonios.core.sdk.BrowserIam;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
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
import java.time.Clock;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

import static org.chthonios.core.bus.Headers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("in-memory")
@DirtiesContext
class BrowserNavigationTest {
    private static final URI ROOT = URI.create("http://localhost:" + TestSocketUtils.findAvailableTcpPort());
    private static final String LINK = "/namespaces/web/Template/";
    private static final String FIRST = LINK + "first?apiVersion=iac.chthonios.org/v1";
    private static final String SECOND = LINK + "second";
    private static final String HTML = "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8";

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry properties) {
        int ldap = TestSocketUtils.findAvailableTcpPort();
        properties.add("spring.ldap.embedded.port", () -> ldap);
        properties.add("server.port", ROOT::getPort);
        properties.add("chthonios.service.iam.base-url", () -> ROOT + "/iam");
        for (String service : List.of("iam", "iac", "datastore")) {
            properties.add("chthonios.service." + service + ".db.jdbc-url", () ->
                    "jdbc:h2:mem:browser-" + service + ";INIT=CREATE SCHEMA IF NOT EXISTS " + service
                            + "\\;SET SCHEMA " + service);
        }
    }

    @Autowired BrowserNavigation navigation;


    private MockHttpServletRequest read(String path, String accept) {
        var request = new MockHttpServletRequest("GET", path);
        request.addHeader("Accept", accept);
        return request;
    }

    @Test
    void onlyDocumentNavigationsWithoutCredentialsQualify() {
        assertTrue(navigation.eligible(read(SECOND, HTML)));
        assertTrue(navigation.eligible(read("/documents/web/example", "text/html")));
        for (String accept : List.of("*/*", "application/json", "text/html;q=0,*/*",
                "application/json,text/html;q=0.3", "text/html;q=broken")) {
            assertFalse(navigation.eligible(read(SECOND, accept)), accept);
        }
        for (String header : List.of("Authorization", IAM_PASSPHRASE, IAM_TOKEN, IAM_AUTHORIZATION,
                IAC_DRY_RUN, CLI_CHANNEL, "X-Requested-With", "Sec-Fetch-Mode", "Sec-Fetch-Dest", "Purpose")) {
            var request = read(SECOND, HTML);
            request.addHeader(header, "prefetch");
            assertFalse(navigation.eligible(request), header);
        }
        for (String path : List.of("//outside", "https://outside", "/namespaces/web/../secret",
                "/namespaces/web/%252fevil", "/login/callback", "/iam/realms/default/login")) {
            assertFalse(navigation.eligible(read(path, HTML)), path);
        }
        var cli = read(SECOND, HTML);
        cli.addHeader("User-Agent", "curl/8.0");
        assertFalse(navigation.eligible(cli));
        var request = read(SECOND, HTML);
        request.setMethod("POST");
        assertFalse(navigation.eligible(request));
        request.setMethod("GET");
        request.setQueryString("dryRun=true");
        assertFalse(navigation.eligible(request));
    }

    private BrowserNavigation configured(BrowserIam client, boolean enabled) {
        return new BrowserNavigation(new IacApplication("compute"),
                new TrustedRealms("https://iam.test", List.of("default", "second")), client, null,
                enabled, "", "https://compute.test", "");
    }

    @Test
    void ineligibleCallbacksNeverRedirectOrTouchBrowserState() {
        var client = mock(BrowserIam.class);
        String path = "/login/callback";
        var disabled = read(path, HTML);
        var fetch = read(path, HTML);
        fetch.addHeader("Sec-Fetch-Mode", "cors");
        var explicit = read(path, HTML);
        explicit.addHeader("Authorization", "Bearer supplied");
        for (var request : List.of(disabled, read(path, "application/json"), fetch, explicit)) {
            String state = "a".repeat(43);
            request.addParameter("state", state);
            request.addParameter("code", "b".repeat(43));
            request.addParameter("iss", "https://iam.test/realms/default");
            request.setCookies(new Cookie("iac-compute-" + state, "default." + "c".repeat(43)));
            var response = new MockHttpServletResponse();
            new BrowserCallback(configured(client, request != disabled), Clock.systemUTC()).callback(request, response);
            assertEquals(400, response.getStatus());
            assertNull(response.getHeader("Location"));
            assertNull(response.getHeader("Set-Cookie"));
        }
        verifyNoInteractions(client);
    }

    @Test
    void onlyTheStructuredDenialCanOfferTrustedRealmsBeforeSso() throws Exception {
        var client = mock(BrowserIam.class);
        var disabled = configured(client, false);
        var request = read(SECOND, HTML);
        var response = new MockHttpServletResponse();
        assertFalse(disabled.eligible(request));
        assertFalse(disabled.onDenial(request, response, new InteractiveLoginRequiredException()));
        var enabled = configured(client, true);
        assertFalse(enabled.onDenial(request, response, new InvalidCredentialException()));
        assertFalse(enabled.onDenial(request, response, new RemoteException("InteractiveLoginRequiredException", "", "", "")));
        assertTrue(enabled.onDenial(request, response, new RemoteException(
                InteractiveLoginRequiredException.class.getName(), "", "", "")));
        assertTrue(response.getHeader("Location").startsWith("/login/choose?"));
        var controls = new BrowserCallback(enabled, Clock.systemUTC());
        var choose = read("/login/choose", HTML);
        choose.addParameter("path", SECOND);
        response = new MockHttpServletResponse();
        controls.choose(choose, response);
        assertTrue(response.getContentAsString().contains("Continue with default"));
        assertTrue(response.getContentAsString().contains("Switch to second"));
        var start = read("/login/start", HTML);
        start.addParameter("path", SECOND);
        start.addParameter("realm", "https://outside");
        controls.start(start, response);
        assertEquals(400, response.getStatus());
        verifyNoInteractions(client);
        start.setParameter("realm", "second");
        String issuer = "https://iam.test/realms/second";
        when(client.start(eq("second"), eq("compute"), eq(SECOND), anyString())).thenReturn(
                new Iam.Reply(200, new ObjectMapper().createObjectNode().put("issuer", issuer)
                        .put("state", "a".repeat(43)).put("authorization_url", issuer + "/oauth2/authorize?test")));
        var first = new MockHttpServletResponse();
        controls.start(start, first);
        var second = new MockHttpServletResponse();
        controls.start(start, second);
        assertEquals(303, first.getStatus());
        assertTrue(first.getHeader("Set-Cookie").contains("Secure"));
        assertNotEquals(first.getHeader("Set-Cookie"), second.getHeader("Set-Cookie"));
    }

    @Test
    void resolverOutageAndMachineRefusalNeverRetryAnonymously() throws Exception {
        var client = mock(BrowserIam.class);
        var enabled = configured(client, true);
        String handle = "b".repeat(43);
        var request = read(SECOND, HTML);
        request.setCookies(new Cookie("iac-compute", "default." + handle));
        when(client.resolve("default", handle)).thenThrow(new java.io.IOException())
                .thenReturn(new Iam.Reply(401, new ObjectMapper().createObjectNode().put("error", "invalid_client")))
                .thenReturn(new Iam.Reply(403, null));
        var handler = new HandlerMethod(new ResourceApi(), ResourceApi.class.getMethod("getObjectMapper"));
        for (int status : List.of(503, 503, 403)) {
            var response = new MockHttpServletResponse();
            assertFalse(enabled.preHandle(request, response, handler));
            assertEquals(status, response.getStatus());
            assertNull(response.getHeader("Location"));
            assertNull(response.getHeader("Set-Cookie"));
        }
    }

    @Test
    void reverseCallbacksPreserveTheLinkAndExplicitCredentialsAlwaysWin(@Autowired CamelContext camel) throws Exception {
        var cookies = new CookieManager();
        var leaked = new AtomicBoolean();
        var monitor = new EventNotifierSupport() {
            @Override public void notify(CamelEvent event) {
                if (event instanceof CamelEvent.ExchangeSendingEvent sent
                        && sent.getExchange().getMessage().getHeader("Cookie") != null) leaked.set(true);
            }
        };
        camel.getManagementStrategy().addEventNotifier(monitor);
        monitor.start();
        try (var client = HttpClient.newBuilder().cookieHandler(cookies).build()) {
            String fixtures = """
                    apiVersion: iac.chthonios.org/v1
                    kind: Template
                    metadata: {namespace: web, name: first}
                    spec: {type: thymeleaf, mode: text, contentType: text/plain, definition: Hello}
                    ---
                    apiVersion: iac.chthonios.org/v1
                    kind: Template
                    metadata: {namespace: web, name: second}
                    spec: {type: thymeleaf, mode: text, contentType: text/plain, definition: Hello}
                    ---
                    apiVersion: rbac.chthonios.org/v1
                    kind: Role
                    metadata: {namespace: web, name: reader}
                    spec:
                      rules: [{apiGroups: [iac.chthonios.org], resources: [Template], verbs: [get]}]
                    ---
                    apiVersion: rbac.chthonios.org/v1
                    kind: RoleBinding
                    metadata: {namespace: web, name: reader}
                    spec:
                      subjects:
                        - {kind: User, name: bob, apiGroup: rbac.chthonios.org}
                        - {kind: Cryptograph, name: chthonios, apiGroup: iac.chthonios.org}
                      roleRef: {kind: Role, name: reader, apiGroup: rbac.chthonios.org}
                    """;
            var apply = HttpRequest.newBuilder(ROOT.resolve("/resources")).header(IAM_PASSPHRASE, "changeit")
                    .header("Content-Type", "application/yaml").POST(HttpRequest.BodyPublishers.ofString(
                            fixtures + "---\n" + fixtures.replace("web", "restricted").replace("bob", "ben"))).build();
            assertEquals(200, send(client, apply).statusCode());
            var initial = get(client, FIRST, "text/html");
            assertTrue(initial.headers().allValues("WWW-Authenticate").isEmpty());
            var page = get(client, location(initial), HTML);
            assertEquals(200, page.statusCode());
            var csrf = Pattern.compile("name=\"_csrf\"[^>]*value=\"([^\"]+)\"").matcher(page.body());
            assertTrue(csrf.find());
            var login = HttpRequest.newBuilder(ROOT.resolve("/iam/realms/default/login"))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString("username=bob&password=bobspassword&_csrf=" + csrf.group(1))).build();
            String first = location(get(client, location(send(client, login)), HTML));
            String second = location(get(client, location(get(client, SECOND, HTML)), HTML));
            assertEquals("/login/failed?status=400", location(get(client, second.replace("iss=", "iss=wrong"), HTML)));
            assertEquals(SECOND, location(get(client, second, HTML)));
            assertEquals("/login/failed?status=400", location(get(client, second, HTML)));
            assertEquals(FIRST, location(get(client, first, HTML)));
            var result = get(client, FIRST, "text/html");
            assertEquals(200, result.statusCode());
            assertTrue(result.headers().firstValue("Content-Type").orElseThrow().startsWith("application/json"));
            assertTrue(result.body().contains("Hello"));
            assertEquals(401, get(client, FIRST, "application/json").statusCode());
            assertEquals(401, get(client, FIRST, "*/*").statusCode());
            var denied = get(client, FIRST.replace("web", "restricted"), HTML);
            assertEquals(403, denied.statusCode());
            assertTrue(denied.headers().allValues("Location").isEmpty());
            assertTrue(denied.body().contains("/iam/realms/default/login"));
            var account = get(client, "/iam/realms/default/login", HTML);
            csrf.reset(account.body());
            assertTrue(csrf.find());
            var logout = HttpRequest.newBuilder(ROOT.resolve("/iam/realms/default/logout"))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString("_csrf=" + csrf.group(1))).build();
            assertEquals("/iam/realms/default/signed-out", location(send(client, logout)));
            var explicit = HttpRequest.newBuilder(ROOT.resolve(FIRST)).header("Accept", HTML)
                    .header("Authorization", "Bearer invalid").build();
            var rejected = send(client, explicit);
            assertEquals(401, rejected.statusCode());
            assertTrue(rejected.headers().allValues("Set-Cookie").isEmpty());
            var stale = get(client, FIRST, HTML);
            assertEquals(303, stale.statusCode());
            assertEquals(1, stale.headers().allValues("Set-Cookie").stream().filter(v -> v.contains("Max-Age=0")).count());
            assertTrue(get(client, location(stale), HTML).body().contains("name=\"username\""));
            assertFalse(leaked.get());
            assertTrue(cookies.getCookieStore().getCookies().stream().noneMatch(c -> c.getName().equals("JSESSIONID")));
        } finally {
            camel.getManagementStrategy().removeEventNotifier(monitor);
            monitor.stop();
        }
    }

    private static String location(HttpResponse<String> reply) {
        assertEquals(303, reply.statusCode());
        return reply.headers().firstValue("Location").orElseThrow();
    }

    private static HttpResponse<String> get(HttpClient client, String path, String accept) throws Exception {
        return send(client, HttpRequest.newBuilder(ROOT.resolve(path)).header("Accept", accept).build());
    }

    private static HttpResponse<String> send(HttpClient client, HttpRequest request) throws Exception {
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
