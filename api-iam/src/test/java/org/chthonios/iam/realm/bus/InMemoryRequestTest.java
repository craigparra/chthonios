package org.chthonios.iam.realm.bus;

import ch.qos.logback.classic.Level;
import jakarta.servlet.Filter;
import org.apache.camel.CamelContext;
import org.apache.camel.Exchange;
import org.apache.camel.support.DefaultExchange;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.iam.realm.oauth.CapturedLog;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.i18n.LocaleContext;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.context.i18n.SimpleLocaleContext;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.server.authorization.context.AuthorizationServerContext;
import org.springframework.security.oauth2.server.authorization.context.AuthorizationServerContextHolder;
import org.springframework.security.oauth2.server.authorization.settings.AuthorizationServerSettings;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.debug.DebugFilter;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.DispatcherServlet;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.chthonios.core.bus.Headers.CORRELATION_ID;
import static org.chthonios.core.bus.Headers.IAM_AUTHORIZATION;
import static org.chthonios.core.bus.Headers.IAM_OPERATION;
import static org.chthonios.core.bus.Headers.IAM_REALM;
import static org.chthonios.core.bus.Headers.IAM_STATUS;
import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.chthonios.iam.realm.oauth.OAuthCalls.basic;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Runs messages on the test's own thread, as a consumer thread or the caller of a {@code direct:} endpoint does. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles({PROFILE_IN_MEMORY, "realms"})
@DirtiesContext
class InMemoryRequestTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private record Reply(int status, JsonNode body, Map<String, Object> headers) {
        String token() {
            return "Bearer " + body.get("access_token").asString();
        }
    }

    private record OtherIssuer(String getIssuer) implements AuthorizationServerContext {
        @Override
        public AuthorizationServerSettings getAuthorizationServerSettings() {
            return AuthorizationServerSettings.builder().build();
        }
    }

    @Autowired
    private RealmRoutes routes;
    @Autowired
    private CamelContext camel;
    @Autowired
    private DispatcherServlet servlet;

    @BeforeEach
    @AfterEach
    void emptyThread() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
        LocaleContextHolder.resetLocaleContext();
        AuthorizationServerContextHolder.resetContext();
        ThreadLocalState.clear();
    }

    private Reply send(String realm, String operation, String authorization, String body) {
        return send(routes, realm, operation, authorization, body);
    }

    private Reply send(RealmRoutes routes, String realm, String operation, String authorization, String body) {
        Exchange exchange = new DefaultExchange(camel);
        exchange.getMessage().setHeader(CORRELATION_ID, "c-1");
        exchange.getMessage().setHeader(IAM_REALM, realm);
        exchange.getMessage().setHeader(IAM_OPERATION, operation);
        exchange.getMessage().setHeader(IAM_AUTHORIZATION, authorization);
        exchange.getMessage().setBody(body);
        routes.process(exchange);
        String text = exchange.getMessage().getBody(String.class);
        return new Reply(Integer.parseInt((String) exchange.getMessage().getHeader(IAM_STATUS)),
                text.isEmpty() ? null : JSON.readTree(text), exchange.getMessage().getHeaders());
    }

    private Reply signIn() {
        Reply reply = send("default", "token", basic("bob", "bobspassword"), "{\"grant_type\":\"client_credentials\"}");
        assertEquals(200, reply.status());
        return reply;
    }

    private RealmRoutes broken(Filter chain) {
        return new RealmRoutes(new RealmDispatcher(chain, servlet), "", "id", "direct:unused");
    }

    @Test
    void leavesNothingBehindOnTheThread() {
        ThreadLocalState.putCorrelationId("caller");
        String bob = signIn().token();
        assertEquals("bob", send("default", "userinfo", bob, "{}").body().get("sub").asString());
        assertEquals(200, send("default", "discovery", null, "{}").status());
        assertEquals(401, send("default", "groups", null, "{}").status());

        assertNull(SecurityContextHolder.getContext().getAuthentication());
        assertNull(RequestContextHolder.getRequestAttributes());
        assertNull(LocaleContextHolder.getLocaleContext());
        assertNull(AuthorizationServerContextHolder.getContext());
        assertEquals(Map.of(CORRELATION_ID, "caller"), ThreadLocalState.headers.get());
    }

    @Test
    void givesTheCallerItsOwnContextsBackAndNeverUsesThem() {
        String bob = signIn().token();
        MockHttpServletRequest outer = new MockHttpServletRequest();
        outer.addHeader(HttpHeaders.AUTHORIZATION, bob);
        SecurityContext security = new SecurityContextImpl(new TestingAuthenticationToken("outer", "x", "ROLE_ADMIN"));
        RequestAttributes request = new ServletRequestAttributes(outer);
        LocaleContext locale = new SimpleLocaleContext(Locale.FRENCH);
        AuthorizationServerContext issuer = new OtherIssuer("https://outer.example.org");
        SecurityContextHolder.setContext(security);
        RequestContextHolder.setRequestAttributes(request);
        LocaleContextHolder.setLocaleContext(locale);
        AuthorizationServerContextHolder.setContext(issuer);
        ThreadLocalState.headers.get().putAll(Map.of(CORRELATION_ID, "outer", "other", "kept"));

        RealmRoutes failing = broken((in, out, next) -> {
            assertNull(SecurityContextHolder.getContext().getAuthentication());
            assertNull(AuthorizationServerContextHolder.getContext());
            assertSame(in, ((ServletRequestAttributes) RequestContextHolder.getRequestAttributes()).getRequest());
            assertEquals(Map.of(CORRELATION_ID, "outer"), ThreadLocalState.headers.get());
            SecurityContextHolder.setContext(new SecurityContextImpl(new TestingAuthenticationToken("inner", "x")));
            LocaleContextHolder.setLocale(Locale.JAPANESE);
            AuthorizationServerContextHolder.setContext(new OtherIssuer("https://inner.example.org"));
            ThreadLocalState.clear();
            throw new StackOverflowError("on purpose");
        });
        try (CapturedLog faults = new CapturedLog(RealmRoutes.class)) {
            for (int expected : new int[]{401, 200, 500, 400}) {
                Reply reply = switch (expected) {
                    case 401 -> send("default", "userinfo", null, "{}");
                    case 200 -> send("default", "userinfo", bob, "{}");
                    case 500 -> send(failing, "default", "userinfo", bob, "{}");
                    default -> send("default", "no-such-operation", bob, "{}");
                };
                assertEquals(expected, reply.status());
                assertSame(security, SecurityContextHolder.getContext());
                assertSame(request, RequestContextHolder.getRequestAttributes());
                assertSame(locale, LocaleContextHolder.getLocaleContext());
                assertSame(issuer, AuthorizationServerContextHolder.getContext());
                assertEquals(Map.of(CORRELATION_ID, "outer", "other", "kept"), ThreadLocalState.headers.get());
            }
            assertTrue(faults.at(Level.ERROR).getFirst()
                    .startsWith("Answered 500 to userinfo in realm default, " + CORRELATION_ID
                            + " c-1: java.lang.StackOverflow"));
            assertFalse(faults.all().toString().contains("on purpose"));
        }
    }

    @Test
    void twoCallersOnOneThreadStaySeparate() {
        String bob = signIn().token();
        Filter leaky = (in, out, next) -> {
            SecurityContextHolder.setContext(new SecurityContextImpl(new TestingAuthenticationToken("bob", "x", "a")));
            throw new OutOfMemoryError("on purpose");
        };
        assertEquals(200, send("default", "groups", bob, "{}").status());
        assertEquals(401, send("default", "groups", null, "{}").status());
        try (CapturedLog faults = new CapturedLog(RealmRoutes.class)) {
            assertEquals(500, send(broken(leaky), "default", "groups", bob, "{}").status());
            assertEquals(1, faults.at(Level.ERROR).size());
        }
        assertEquals(401, send("default", "groups", null, "{}").status());
        assertEquals(200, send("default", "groups", bob, "{}").status());
    }

    @Test
    void repliesWithoutTheCredentials() {
        Reply reply = signIn();
        assertEquals(Map.of(IAM_STATUS, "200", CORRELATION_ID, "c-1"), new HashMap<>(reply.headers()));
        Reply refused = send("default", "no-such-operation", "Basic c2VjcmV0", "{\"password\":\"hunter2\"}");
        assertEquals(Map.of(IAM_STATUS, "400", CORRELATION_ID, "c-1"), new HashMap<>(refused.headers()));
        assertFalse(refused.body().toString().contains("hunter2"));
    }

    /** {@code chthonios.adapter.ldap.debug} puts Spring's debug filter in front, which logs every header. */
    @Test
    void theDebugFilterDoesNotSeeTheCredentials() {
        DebugFilter debug = new DebugFilter(new FilterChainProxy(List.of()));
        try (AllLogs logs = new AllLogs(); CapturedLog faults = new CapturedLog(RealmRoutes.class)) {
            send(broken(debug), "default", "jwks", "Basic c2VjcmV0", "{}");
            assertFalse(logs.text().contains("c2VjcmV0"), logs.text());
            assertFalse(faults.all().toString().contains("c2VjcmV0"));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"../partners", "default/oauth2/token?", "DEFAULT", "", " ", "default\n", "default;a=b"})
    void aRealmNameCannotChangeThePath(String realm) {
        Reply reply = send(realm, "jwks", null, "{}");
        assertEquals(400, reply.status());
        assertEquals("invalid_request", reply.body().get("error").asString());
    }

    @Test
    void theRealmIsTheDefaultOneWhenNoneIsNamed() {
        assertEquals("http://localhost:8080/iam/realms/default",
                send(null, "discovery", null, "{}").body().get("issuer").asString());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "a b|a%20b", "a/b|a%2Fb", "a;b=c|a%3Bb%3Dc", "a?b=c|a%3Fb%3Dc", "a#b|a%23b", "a+b|a%2Bb", "Zoë|Zo%C3%AB",
            "a%2Fb|a%252Fb", "a&b|a%26b", "..|..", "😀|%F0%9F%98%80"})
    void aPathFieldStaysOneSegment(String name, String encoded) {
        InMemoryRequest request = InMemoryRequest.of("/iam/realms", "staff", RealmOperation.ADMIN_CLIENTS_SECRET, null,
                JSON.createObjectNode().put("clientId", name), null);
        assertEquals("/iam/realms/staff/admin/clients/" + encoded + "/secret", request.getRequestURI());
        assertEquals("/iam/realms/staff/admin/clients/" + name + "/secret", request.getServletPath());
        assertNull(request.getQueryString());
        assertTrue(request.getParameterMap().isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"name\":null}", "{\"name\":\"\"}", "{\"name\":\" \"}", "{\"name\":\"\\u3000\"}",
            "{\"name\":5}", "{\"name\":[\"a\"]}", "{\"name\":{\"a\":1}}", "{\"name\":true}", "{\"name\":\"a\\ud800\"}"})
    void aPathFieldMustBeText(String fields) {
        assertThrows(OAuth2AuthenticationException.class, () -> InMemoryRequest.of("/realms", "staff",
                RealmOperation.ADMIN_GROUPS_GET, null, (ObjectNode) JSON.readTree(fields),
                null));
        assertEquals(400, send("staff", "admin.groups.get", null, fields).status());
    }

    @Test
    void theRequestHoldsOnlyWhatTheMessageMaySet() {
        InMemoryRequest request = InMemoryRequest.of("/realms", "default", RealmOperation.GROUPS, "Bearer x",
                JSON.createObjectNode().put("subject", "a&b=c d+é"), null);
        assertEquals("GET", request.getMethod());
        assertEquals("subject=a%26b%3Dc%20d%2B%C3%A9", request.getQueryString());
        assertEquals("a&b=c d+é", request.getParameter("subject"));
        assertEquals("Bearer x", request.getHeader("authorization"));
        assertEquals(1, Collections.list(request.getHeaderNames()).size());
        assertNull(request.getRemoteUser());
        assertNull(request.getUserPrincipal());
        assertNull(request.getSession(false));
        assertThrows(UnsupportedOperationException.class, request::getSession);
        assertThrows(UnsupportedOperationException.class, request::startAsync);
        assertThrows(UnsupportedOperationException.class, request::getParts);
        assertFalse(request.toString().contains("Bearer"));
    }

    @Test
    void aResponseBehavesAsTheServersWould() throws Exception {
        InMemoryResponse response = new InMemoryResponse();
        response.getWriter().write("partial é");
        response.setHeader("X-A", "1");
        response.addHeader("x-a", "2");
        assertEquals("partial é", response.body());
        assertEquals(List.of("1", "2"), List.copyOf(response.getHeaders("X-a")));
        response.sendError(404);
        assertEquals(404, response.getStatus());
        assertEquals("not_found", JSON.readTree(response.body()).get("error").asString());
        assertTrue(response.isCommitted());
        response.setStatus(200);
        assertEquals(404, response.getStatus());
        assertThrows(IllegalStateException.class, response::resetBuffer);
        assertThrows(IllegalStateException.class, () -> response.sendError(500));

        String sent = response.body();
        response.getWriter().write("late");
        response.getOutputStream().write('!');
        response.getOutputStream().write("late".getBytes(StandardCharsets.UTF_8));
        response.flushBuffer();
        assertEquals(sent, response.body());
    }

    @Test
    void aFlushedResponseCanStillBeAddedTo() throws Exception {
        InMemoryResponse response = new InMemoryResponse();
        response.getWriter().write("a");
        response.flushBuffer();
        response.getWriter().write("b");
        response.getOutputStream().write('c');
        assertEquals(Set.of('a', 'b', 'c'), response.body().chars().mapToObj(c -> (char) c)
                .collect(Collectors.toSet()));
    }

    @Test
    void aCorrelationIdCannotBreakTheLogLine() {
        Exchange exchange = new DefaultExchange(camel);
        exchange.getMessage().setHeader(CORRELATION_ID, "c'\nAnswered 200\u2028x");
        exchange.getMessage().setHeader(IAM_OPERATION, "jwks");
        try (AllLogs logs = new AllLogs()) {
            broken((in, out, next) -> {
                throw new IllegalStateException();
            }).process(exchange);
            String said = logs.text();
            assertEquals(2, said.split("c\\\\u0027\\\\u000aAnswered 200\\\\u2028x", -1).length - 1, said);
            assertFalse(said.contains("\nAnswered 200"), said);
        }
    }

    @Test
    void aMessageMayHaveOneMebibyte() {
        String padded = "{}" + " ".repeat((1 << 20) - 2);
        assertEquals(200, send("default", "jwks", null, padded).status());
        String accents = "{\"colour\":\"" + "é".repeat(600_000) + "\"}";
        for (String body : List.of(padded + " ", accents, "x".repeat(1 << 21))) {
            Reply reply = send("default", "jwks", null, body);
            assertEquals(400, reply.status());
            assertEquals("invalid_request", reply.body().get("error").asString());
            assertTrue(reply.body().get("error_description").asString().contains("1 MiB"), reply.body()::toString);
        }
    }
}
