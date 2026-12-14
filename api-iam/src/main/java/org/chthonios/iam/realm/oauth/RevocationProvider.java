package org.chthonios.iam.realm.oauth;

import org.chthonios.iam.realm.RealmContext;
import org.chthonios.iam.realm.pat.PatService;
import org.chthonios.iam.realm.web.OAuthErrors;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2TokenRevocationAuthenticationToken;

/**
 * Refuses to revoke an access token: services check one without asking IAM, so the caller would wrongly believe it had
 * stopped working. A personal access token is refused too, even while its owner holds none of its
 * grants, because only revoking it at {@code /tokens} stops it for good. A token that is not valid needs no revoking, which RFC 7009 counts as success.
 *
 * @since 1.0.0
 */
class RevocationProvider implements AuthenticationProvider {

    private final OAuth2AuthorizationService authorizations;
    private final PatService pats;
    private final RefreshFamilies families;

    RevocationProvider(OAuth2AuthorizationService authorizations, PatService pats, RefreshFamilies families) {
        this.families = families;
        this.authorizations = authorizations;
        this.pats = pats;
    }

    @Override
    public Authentication authenticate(Authentication authentication) {
        OAuth2TokenRevocationAuthenticationToken request = (OAuth2TokenRevocationAuthenticationToken) authentication;
        String token = request.getToken();
        if (PatService.isPat(token) ? pats.isRevocable(RealmContext.current(), token)
                : authorizations.findByToken(token, null) != null) {
            throw OAuthErrors.refused(OAuth2ErrorCodes.UNSUPPORTED_TOKEN_TYPE);
        }
        if (request.getPrincipal() instanceof OAuth2ClientAuthenticationToken client
                && ClientAuthenticationMethod.NONE.equals(client.getClientAuthenticationMethod())) {
            families.revoke(RealmContext.current().name(), client.getRegisteredClient().getClientId(), token);
        }
        return request;
    }

    @Override
    public boolean supports(Class<?> authentication) {
        return OAuth2TokenRevocationAuthenticationToken.class.isAssignableFrom(authentication);
    }
}
