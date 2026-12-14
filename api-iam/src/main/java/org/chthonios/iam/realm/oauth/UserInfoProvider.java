package org.chthonios.iam.realm.oauth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.chthonios.iam.realm.user.RealmUser;
import org.chthonios.iam.realm.web.Caller;
import org.chthonios.iam.realm.web.OAuthErrors;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.oidc.OidcUserInfo;
import org.springframework.security.oauth2.core.oidc.StandardClaimNames;
import org.springframework.security.oauth2.server.authorization.oidc.authentication.OidcUserInfoAuthenticationToken;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Describes the caller from the realm's user sources. Spring's own provider describes only someone who signed in
 * through a browser and so has an ID token.
 *
 * @since 1.0.0
 */
class UserInfoProvider implements AuthenticationProvider {

    @Override
    public Authentication authenticate(Authentication authentication) {
        Authentication bearer = (Authentication) authentication.getPrincipal();
        Caller caller = (Caller) bearer.getPrincipal();
        if (bearer.getDetails() == InteractiveTokens.class && !caller.scopes().contains("openid")) {
            throw OAuthErrors.refused(OAuth2ErrorCodes.INSUFFICIENT_SCOPE);
        }
        try {
            return new OidcUserInfoAuthenticationToken(bearer, new OidcUserInfo(describe(caller)));
        } catch (OAuth2AuthenticationException e) {
            throw e;
        } catch (RuntimeException e) {
            // Spring's endpoint would report anything else as a bad request and drop the cause.
            throw new OAuth2AuthenticationException(new OAuth2Error(OAuth2ErrorCodes.SERVER_ERROR), e);
        }
    }

    private static Map<String, Object> describe(Caller caller) {
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put(StandardClaimNames.SUB, caller.subject());
        // External sign-ins assert only the canonical subject. A password profile is a separate source.
        if (!caller.client() && caller.evidenceId() == null) {
            RealmUser user = caller.realm().users().find(caller.subject())
                    .orElseThrow(() -> OAuthErrors.refused(OAuth2ErrorCodes.INVALID_TOKEN));
            claims.put(StandardClaimNames.PREFERRED_USERNAME, user.username());
            claims.put(StandardClaimNames.NAME, user.displayName());
            claims.put(StandardClaimNames.EMAIL, user.email());
            claims.values().removeIf(value -> !StringUtils.hasText((String) value));
        }
        return claims;
    }

    /**
     * Writes a refusal, or throws what stopped the provider so that {@link RealmContextFilter} reports it.
     *
     * @param request   the request refused
     * @param response  the response to write to
     * @param exception the refusal
     * @throws IOException when the response cannot be written
     */
    static void refused(HttpServletRequest request, HttpServletResponse response, AuthenticationException exception)
            throws IOException {
        if (exception.getCause() instanceof RuntimeException fault) {
            throw fault;
        }
        OAuthErrors.write(request, response, exception);
    }

    @Override
    public boolean supports(Class<?> authentication) {
        return OidcUserInfoAuthenticationToken.class.isAssignableFrom(authentication);
    }
}
