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
import org.chthonios.iam.realm.web.OAuthErrors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.server.authorization.context.AuthorizationServerContext;
import org.springframework.security.oauth2.server.authorization.context.AuthorizationServerContextHolder;
import org.springframework.security.oauth2.server.authorization.settings.AuthorizationServerSettings;
import org.springframework.security.web.firewall.RequestRejectedException;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher.MatchResult;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * Finds the realm a request is for and lets only the listed endpoints through: Spring adds others that are not
 * offered. For API requests it gives every failure the reply {@link OAuthErrors} writes, whether Spring MVC, a source that could not
 * answer or a fault in IAM caused it. Otherwise the server's own error page would describe it. Only an error of the Java
 * machine itself, such as running out of memory, is left to the server.
 *
 * @since 1.0.0
 */
public class RealmContextFilter extends OncePerRequestFilter {

    private static final Logger LOG = LoggerFactory.getLogger(RealmContextFilter.class);

    private final Realms realms;
    private final List<? extends RequestMatcher> endpoints;
    private final AuthorizationServerSettings settings;
    private final Predicate<Realm> browser;
    private final OutageLog outages = new OutageLog(Ticker.systemTicker());

    /**
     * @param realms    the realms served
     * @param endpoints the endpoints offered, each with the realm's name as the path variable {@code realm}
     * @param settings  the paths of Spring's endpoints
     */
    RealmContextFilter(Realms realms, List<? extends RequestMatcher> endpoints, AuthorizationServerSettings settings) {
        this(realms, endpoints, settings, null);
    }

    /**
     * Selects the same trusted issuer for browser pages without wrapping HTML replies in API error handling.
     *
     * @param realms the realms served
     * @param endpoints the browser routes
     * @param enabled whether the realm offers these pages
     * @return the browser context filter
     */
    public static RealmContextFilter pages(Realms realms, List<? extends RequestMatcher> endpoints,
                                           Predicate<Realm> enabled) {
        return new RealmContextFilter(realms, endpoints,
                AuthorizationServerSettings.builder().multipleIssuersAllowed(true).build(), enabled);
    }

    private RealmContextFilter(Realms realms, List<? extends RequestMatcher> endpoints,
                               AuthorizationServerSettings settings, Predicate<Realm> browser) {
        this.browser = browser;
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
        if (browser != null && realm.filter(browser).isEmpty()) {
            response.setStatus(404);
            return;
        }
        if (realm.isEmpty()) {
            OAuthErrors.write(response, OAuthErrors.refused(OAuthErrors.NOT_FOUND));
            return;
        }
        if (browser != null && !browserRequest(request, realm.get())) {
            response.setStatus(400);
            return;
        }
        if (!readable(request, realm.get())) {
            if (browser != null) {
                response.setStatus(400);
                return;
            }
            OAuthErrors.write(response, OAuthErrors.refused(OAuth2ErrorCodes.INVALID_REQUEST));
            return;
        }
        // Spring has already set a context whose issuer comes from the request's address.
        AuthorizationServerContext previous = AuthorizationServerContextHolder.getContext();
        AuthorizationServerContextHolder.setContext(new RealmContext(realm.get(), settings));
        try {
            chain.doFilter(new LimitedBody(request), browser == null ? new JsonErrors(response) : response);
        } catch (ServletException | RuntimeException | Error e) {
            if (e instanceof VirtualMachineError || response.isCommitted()) {
                throw e;
            }
            response.resetBuffer();
            if (browser != null) {
                // Exception messages may include callback parameters or credentials.
                LOG.error("Browser request failed in realm '{}' ({})", realm.get().name(), e.getClass().getName());
                response.setStatus(cause(e, SourceUnavailableException.class) == null ? 500 : 503);
            } else {
                OAuthErrors.write(response, OAuthErrors.refused(code(realm.get(), e)));
            }
        } finally {
            AuthorizationServerContextHolder.setContext(previous);
        }
    }

    private static boolean browserRequest(HttpServletRequest request, Realm realm) {
        URI issuer = URI.create(realm.issuer());
        int httpPort = issuer.getPort() == -1 ? 80 : issuer.getPort();
        if (!request.isSecure() && !("http".equalsIgnoreCase(issuer.getScheme())
                && issuer.getHost().equalsIgnoreCase(request.getServerName()) && request.getServerPort() == httpPort)) {
            return false;
        }
        // Never merge password or CSRF fields from the URL into a form.
        return !"POST".equals(request.getMethod()) || request.getQueryString() == null
                && request.getContentType() != null && "application/x-www-form-urlencoded"
                .equalsIgnoreCase(request.getContentType().split(";", 2)[0].strip());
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
