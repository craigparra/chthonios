package org.chthonios.core.auth;

import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.ObjectMapper;

import static org.chthonios.core.bus.Headers.IAM_AUTH_DETAILS;
import static org.chthonios.core.bus.Headers.IAM_AUTH_SUBJECT;

/**
 * Makes the identity checked by Spring Security available to the current service operation.
 *
 * @since 1.0.0
 */
public final class CallerContext {
    private CallerContext() {
    }

    /** Copies only a checked principal. Anonymous requests carry no identity. */
    public static void apply(ObjectMapper mapper) {
        var state = ThreadLocalState.headers.get();
        state.remove(IAM_AUTH_DETAILS);
        state.remove(IAM_AUTH_SUBJECT);
        var caller = SecurityContextHolder.getContext().getAuthentication();
        if (caller != null && caller.isAuthenticated() && caller.getPrincipal() instanceof AuthenticationDetails details) {
            state.put(IAM_AUTH_DETAILS, mapper.writeValueAsString(details));
            state.put(IAM_AUTH_SUBJECT, details.name());
        }
    }

    /** Clears the service's request data. Spring Security manages its own context. */
    public static void clear() {
        ThreadLocalState.clear();
    }
}
