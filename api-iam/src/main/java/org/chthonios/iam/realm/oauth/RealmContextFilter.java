package org.chthonios.iam.realm.oauth;

import com.github.benmanes.caffeine.cache.Ticker;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.RealmContext;
import org.chthonios.iam.realm.Realms;
import org.chthonios.iam.realm.user.SourceUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.server.authorization.context.AuthorizationServerContext;
import org.springframework.security.oauth2.server.authorization.context.AuthorizationServerContextHolder;
import org.springframework.security.oauth2.server.authorization.settings.AuthorizationServerSettings;
import org.springframework.security.web.firewall.RequestRejectedException;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher.MatchResult;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

/**
 * Finds the realm a request is for and lets only the listed endpoints through: Spring adds others that are not
 * offered. It also gives every failure the reply {@link OAuthErrors} writes, whether Spring MVC, a source that could not
 * answer or a fault in IAM caused it. Otherwise the server's own error page would describe it. Only an error of the Java
 * machine itself, such as running out of memory, is left to the server.
 *
 * @since 1.0.0
 */
class RealmContextFilter extends OncePerRequestFilter {

    private static final Logger LOG = LoggerFactory.getLogger(RealmContextFilter.class);

    private final Realms realms;
    private final List<? extends RequestMatcher> endpoints;
    private final AuthorizationServerSettings settings;
    private final OutageLog outages = new OutageLog(Ticker.systemTicker());

    /**
     * @param realms    the realms served
     * @param endpoints the endpoints offered, each with the realm's name as the path variable {@code realm}
     * @param settings  the paths of Spring's endpoints
     */
    RealmContextFilter(Realms realms, List<? extends RequestMatcher> endpoints, AuthorizationServerSettings settings) {
        this.realms = realms;
        this.endpoints = List.copyOf(endpoints);
        this.settings = settings;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Optional<Realm> realm = endpoints.stream().map(endpoint -> endpoint.matcher(request))
                .filter(MatchResult::isMatch).findFirst()
                .flatMap(match -> realms.find(match.getVariables().get("realm")));
        if (realm.isEmpty()) {
            OAuthErrors.write(response, OAuthErrors.refused(OAuthErrors.NOT_FOUND));
            return;
        }
        try {
            LimitedBody.require(request.getContentLengthLong());
        } catch (OAuth2AuthenticationException e) {
            OAuthErrors.write(response, e);
            return;
        }
        if (!readable(request, realm.get())) {
            OAuthErrors.write(response, OAuthErrors.refused(OAuth2ErrorCodes.INVALID_REQUEST));
            return;
        }
        // Spring has already set a context whose issuer comes from the request's address.
        AuthorizationServerContext previous = AuthorizationServerContextHolder.getContext();
        AuthorizationServerContextHolder.setContext(new RealmContext(realm.get(), settings));
        try {
            chain.doFilter(new LimitedBody(request), new JsonErrors(response));
        } catch (ServletException | RuntimeException | Error e) {
            if (e instanceof VirtualMachineError || response.isCommitted()) {
                throw e;
            }
            response.resetBuffer();
            OAuthErrors.write(response, OAuthErrors.refused(code(realm.get(), e)));
        } finally {
            AuthorizationServerContextHolder.setContext(previous);
        }
    }

    private String code(Realm realm, Throwable thrown) {
        SourceUnavailableException unavailable = cause(thrown, SourceUnavailableException.class);
        if (unavailable != null) {
            outages.unavailable(realm.name(), unavailable);
            return OAuth2ErrorCodes.TEMPORARILY_UNAVAILABLE;
        }
        // Spring Security checks a header only when something reads it.
        if (cause(thrown, RequestRejectedException.class) != null) {
            return OAuth2ErrorCodes.INVALID_REQUEST;
        }
        outages.failed(realm.name(), thrown);
        return OAuth2ErrorCodes.SERVER_ERROR;
    }

    // The server reads the parameters when first asked, and throws if it cannot. Asking here keeps that apart from a
    // fault in IAM.
    private static boolean readable(HttpServletRequest request, Realm realm) {
        try {
            request.getParameterMap();
            return true;
        } catch (RuntimeException e) {
            // Its message may quote what was sent.
            LOG.debug("The parameters of a request to realm '{}' could not be read: {}", realm.name(),
                    e.getClass().getName());
            return false;
        }
    }

    // Spring wraps what a key source throws, and the dispatcher servlet wraps what a controller throws.
    private static <T extends Throwable> T cause(Throwable thrown, Class<T> type) {
        for (Throwable cause = thrown; cause != null; cause = cause.getCause()) {
            if (type.isInstance(cause)) {
                return type.cast(cause);
            }
        }
        return null;
    }

    /** Writes our reply where Spring MVC would ask the server for its error page. */
    private static class JsonErrors extends HttpServletResponseWrapper {

        JsonErrors(HttpServletResponse response) {
            super(response);
        }

        @Override
        public void sendError(int status) throws IOException {
            resetBuffer();
            OAuthErrors.write((HttpServletResponse) getResponse(), status);
        }

        @Override
        public void sendError(int status, String message) throws IOException {
            sendError(status);
        }
    }
}
