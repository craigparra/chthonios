package org.chthonios.iam.realm.oauth;

import ch.qos.logback.classic.Level;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletInputStream;
import org.chthonios.iam.realm.PasswordForToken;
import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.Realms;
import org.chthonios.iam.realm.user.UserChain;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.mock.web.DelegatingServletInputStream;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.server.authorization.context.AuthorizationServerContextHolder;
import org.springframework.security.oauth2.server.authorization.settings.AuthorizationServerSettings;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;

import java.io.InputStream;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class RealmContextFilterTest {

    private final RealmContextFilter filter = new RealmContextFilter(new Realms(List.of(new Realm("default",
            "https://iam.test/realms/default", "ES256", PasswordForToken.EVERYONE, new UserChain(List.of()),
            List.of()))), List.of(PathPatternRequestMatcher.withDefaults().matcher("/realms/{realm}/groups")),
            AuthorizationServerSettings.builder().multipleIssuersAllowed(true).build());
    private final MockHttpServletResponse response = new MockHttpServletResponse();

    private void run(Throwable thrown) throws Exception {
        FilterChain chain = (request, answer) -> sneak(thrown);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/realms/default/groups");
        filter.doFilter(request, response, chain);
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> void sneak(Throwable thrown) throws T {
        throw (T) thrown;
    }

    static Stream<Named<Throwable>> faults() {
        return Stream.<Throwable>of(new IllegalStateException("broken"), new NoClassDefFoundError("org/example/Gone"),
                new AssertionError("broken")).map(fault -> Named.of(fault.getClass().getSimpleName(), fault));
    }

    @ParameterizedTest
    @MethodSource("faults")
    void aFaultInASecurityFilterIsOursToAnswer(Throwable fault) throws Exception {
        try (CapturedLog log = CapturedLog.ofFailures()) {
            run(fault);
            assertTrue(log.at(Level.ERROR).getFirst().contains(fault.getClass().getName()), log.all()::toString);
        }
        assertEquals(500, response.getStatus());
        assertTrue(response.getContentAsString().contains("\"error\":\"server_error\""),
                response.getContentAsString());
        assertNull(AuthorizationServerContextHolder.getContext());
    }

    /** A request without a length, as when it is sent in chunks, that never ends. */
    @Test
    void readsNoMoreOfABodyThanItMayHave() throws Exception {
        AtomicLong read = new AtomicLong();
        MockHttpServletRequest endless = new MockHttpServletRequest("POST", "/realms/default/groups") {
            @Override
            public ServletInputStream getInputStream() {
                return new DelegatingServletInputStream(new InputStream() {
                    @Override
                    public int read() {
                        // Ends in the end, so a missing limit is a failure and not an endless test.
                        return read.incrementAndGet() > 1 << 23 ? -1 : ' ';
                    }
                });
            }
        };
        filter.doFilter(endless, response, (request, answer) -> assertEquals("invalid_request",
                assertThrows(OAuth2AuthenticationException.class, () -> request.getInputStream().readAllBytes())
                        .getError().getErrorCode()));
        assertTrue(read.get() <= (1 << 20) + 1, () -> read + " bytes");
    }

    @Test
    void aBodyThatSaysItIsTooLongIsNotRead() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/realms/default/groups");
        request.setContent(new byte[1 << 20]);
        filter.doFilter(request, response, (in, answer) ->
                assertEquals(1 << 20, in.getInputStream().readAllBytes().length));
        assertEquals(200, response.getStatus());

        request.setContent(new byte[(1 << 20) + 1]);
        filter.doFilter(request, response, (in, answer) -> fail("read"));
        assertEquals(400, response.getStatus());
        assertTrue(response.getContentAsString().contains("1 MiB"), response.getContentAsString());
    }

    @Test
    void aFaultOfTheJavaMachineIsLetThrough() {
        Error fault = new OutOfMemoryError("test");
        assertSame(fault, assertThrows(OutOfMemoryError.class, () -> run(fault)));
        assertNull(AuthorizationServerContextHolder.getContext());
    }
}
