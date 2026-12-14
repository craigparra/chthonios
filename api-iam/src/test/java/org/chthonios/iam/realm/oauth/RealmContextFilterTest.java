package org.chthonios.iam.realm.oauth;

import ch.qos.logback.classic.Level;
import jakarta.servlet.FilterChain;
import org.chthonios.iam.realm.PasswordForToken;
import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.Realms;
import org.chthonios.iam.realm.user.UserChain;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.server.authorization.context.AuthorizationServerContextHolder;
import org.springframework.security.oauth2.server.authorization.settings.AuthorizationServerSettings;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;

import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

    @Test
    void aFaultOfTheJavaMachineIsLetThrough() {
        Error fault = new OutOfMemoryError("test");
        assertSame(fault, assertThrows(OutOfMemoryError.class, () -> run(fault)));
        assertNull(AuthorizationServerContextHolder.getContext());
    }
}
