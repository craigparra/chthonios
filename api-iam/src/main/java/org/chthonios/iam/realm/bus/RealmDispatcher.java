package org.chthonios.iam.realm.bus;

import jakarta.servlet.Filter;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletException;
import org.chthonios.core.lang.ThreadLocalState;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.i18n.LocaleContext;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.authorization.context.AuthorizationServerContext;
import org.springframework.security.oauth2.server.authorization.context.AuthorizationServerContextHolder;
import org.springframework.security.web.context.AbstractSecurityWebApplicationInitializer;
import org.springframework.security.web.debug.DebugFilter;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.DispatcherServlet;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import static org.chthonios.core.bus.Headers.CORRELATION_ID;

/**
 * Runs a request through the application's own security chain and controllers on the current thread. The thread may
 * belong to a pool, or to a caller that is itself serving an HTTP request, so the request starts without any of the
 * thread's contexts and they are put back afterwards, whatever happens.
 *
 * @since 1.0.0
 */
@Component
class RealmDispatcher {

    private final Filter chain;
    private final DispatcherServlet servlet;

    /**
     * @param chain   Spring Security's filter, with every chain of the application
     * @param servlet what calls the controllers
     */
    RealmDispatcher(@Qualifier(AbstractSecurityWebApplicationInitializer.DEFAULT_FILTER_NAME) Filter chain,
                    DispatcherServlet servlet) {
        // The debug setting wraps the chain in a filter that logs every header, with the credentials.
        this.chain = chain instanceof DebugFilter debug ? debug.getFilterChainProxy() : chain;
        this.servlet = servlet;
    }

    /**
     * @return the application's servlet context
     * @throws IllegalStateException when the web server has not started the servlet
     */
    ServletContext servletContext() {
        return servlet.getServletContext();
    }

    /**
     * @param request a request that has not been sent before: Spring Security marks the ones it has seen, and would not
     *                clear the caller from the thread after a second run
     * @return the response
     * @throws ServletException when something failed that the chain does not answer itself
     * @throws IOException      likewise
     */
    InMemoryResponse send(InMemoryRequest request) throws ServletException, IOException {
        // Deferred, so a context the caller has not needed yet is not loaded here.
        Supplier<SecurityContext> security = SecurityContextHolder.getDeferredContext();
        AuthorizationServerContext issuer = AuthorizationServerContextHolder.getContext();
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        LocaleContext locale = LocaleContextHolder.getLocaleContext();
        Map<String, String> state = new HashMap<>(ThreadLocalState.headers.get());

        InMemoryResponse response = new InMemoryResponse();
        try {
            SecurityContextHolder.clearContext();
            AuthorizationServerContextHolder.resetContext();
            // The correlation ID is the message's own, for what the request calls in turn.
            ThreadLocalState.headers.get().keySet().retainAll(Set.of(CORRELATION_ID));
            // The server's request context filter does this before the security chain.
            LocaleContextHolder.setLocale(request.getLocale());
            ServletRequestAttributes own = new ServletRequestAttributes(request, response);
            RequestContextHolder.setRequestAttributes(own);
            try {
                chain.doFilter(request, response, servlet::service);
            } finally {
                own.requestCompleted();
            }
            return response;
        } finally {
            SecurityContextHolder.setDeferredContext(security);
            AuthorizationServerContextHolder.setContext(issuer);
            RequestContextHolder.setRequestAttributes(attributes);
            LocaleContextHolder.setLocaleContext(locale);
            ThreadLocalState.headers.get().clear();
            ThreadLocalState.headers.get().putAll(state);
        }
    }
}
