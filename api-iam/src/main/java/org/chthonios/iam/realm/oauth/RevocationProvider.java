package org.chthonios.iam.realm.oauth;

import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2TokenRevocationAuthenticationToken;

/**
 * Refuses to revoke an access token: services check one without asking IAM, so the caller would wrongly believe it had
 * stopped working. A token that is not valid needs no revoking, which RFC 7009 counts as success.
 *
 * @since 1.0.0
 */
class RevocationProvider implements AuthenticationProvider {

    private final OAuth2AuthorizationService authorizations;

    RevocationProvider(OAuth2AuthorizationService authorizations) {
        this.authorizations = authorizations;
    }

    @Override
    public Authentication authenticate(Authentication authentication) {
        OAuth2TokenRevocationAuthenticationToken request = (OAuth2TokenRevocationAuthenticationToken) authentication;
        if (authorizations.findByToken(request.getToken(), null) != null) {
            throw OAuthErrors.refused(OAuth2ErrorCodes.UNSUPPORTED_TOKEN_TYPE);
        }
        return request;
    }

    @Override
    public boolean supports(Class<?> authentication) {
        return OAuth2TokenRevocationAuthenticationToken.class.isAssignableFrom(authentication);
    }
}
