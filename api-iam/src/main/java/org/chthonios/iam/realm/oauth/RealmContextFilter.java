package org.chthonios.iam.realm.oauth;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.RealmContext;
import org.chthonios.iam.realm.Realms;
import org.chthonios.iam.realm.user.SourceUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.server.authorization.context.AuthorizationServerContext;
import org.springframework.security.oauth2.server.authorization.context.AuthorizationServerContextHolder;
import org.springframework.security.oauth2.server.authorization.settings.AuthorizationServerSettings;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher.MatchResult;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

/**
 * Finds the realm a request is for and lets only the listed endpoints through: Spring adds others that are not
 * offered. It also turns "a source could not answer", from any endpoint, into a 503.
 *
 * @since 1.0.0
 */
class RealmContextFilter extends OncePerRequestFilter {

    private static final Logger LOG = LoggerFactory.getLogger(RealmContextFilter.class);

    private final Realms realms;
    private final List<? extends RequestMatcher> endpoints;
    private final AuthorizationServerSettings settings;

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
        // Spring has already set a context whose issuer comes from the request's address.
        AuthorizationServerContext previous = AuthorizationServerContextHolder.getContext();
        AuthorizationServerContextHolder.setContext(new RealmContext(realm.get(), settings));
        try {
            chain.doFilter(request, response);
        } catch (ServletException | RuntimeException e) {
            SourceUnavailableException unavailable = unavailable(e);
            if (unavailable == null || response.isCommitted()) {
                throw e;
            }
            LOG.info("Answered 503 for realm '{}': {}", realm.get().name(), unavailable.getMessage());
            OAuthErrors.write(response, OAuthErrors.refused(OAuth2ErrorCodes.TEMPORARILY_UNAVAILABLE));
        } finally {
            AuthorizationServerContextHolder.setContext(previous);
        }
    }

    // Spring wraps what a key source throws, and the dispatcher servlet wraps what a controller throws.
    private static SourceUnavailableException unavailable(Throwable thrown) {
        for (Throwable cause = thrown; cause != null; cause = cause.getCause()) {
            if (cause instanceof SourceUnavailableException unavailable) {
                return unavailable;
            }
        }
        return null;
    }
}
