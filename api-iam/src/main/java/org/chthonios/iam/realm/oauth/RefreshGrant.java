package org.chthonios.iam.realm.oauth;

import org.chthonios.iam.realm.RealmContext;
import org.chthonios.iam.realm.browser.InteractiveAudit;
import org.chthonios.iam.realm.web.OAuthErrors;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AccessTokenAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2RefreshTokenAuthenticationToken;

/** The refresh credential proves possession. No password or machine secret can substitute for it. */
final class RefreshGrant implements AuthenticationProvider {

    private final InteractiveAudit audit;
    private final RefreshFamilies families;
    private final InteractiveTokens tokens;

    RefreshGrant(RefreshFamilies families, InteractiveTokens tokens, InteractiveAudit audit) {
        this.audit = audit;
        this.families = families;
        this.tokens = tokens;
    }

    @Override
    public boolean supports(Class<?> type) {
        return OAuth2RefreshTokenAuthenticationToken.class.isAssignableFrom(type);
    }

    @Override
    public Authentication authenticate(Authentication authentication) {
        var request = (OAuth2RefreshTokenAuthenticationToken) authentication;
        if (!(request.getPrincipal() instanceof OAuth2ClientAuthenticationToken client)
                || !client.isAuthenticated() || !ClientAuthenticationMethod.NONE.equals(client.getClientAuthenticationMethod())) {
            throw OAuthErrors.refused(OAuth2ErrorCodes.UNSUPPORTED_GRANT_TYPE);
        }
        try {
            return rotate(request, client);
        } catch (OAuth2AuthenticationException denied) {
            audit.record("refresh", RealmContext.current().name(), null, null, "denied", null);
            throw denied;
        }
    }

    private Authentication rotate(OAuth2RefreshTokenAuthenticationToken request, OAuth2ClientAuthenticationToken client) {
        return families.rotate(RealmContext.current().name(), client.getRegisteredClient().getClientId(),
                request.getRefreshToken(), (String) request.getAdditionalParameters().get("resource"), request.getScopes(),
                next -> issue(client, next));
    }

    private Authentication issue(OAuth2ClientAuthenticationToken client, RefreshFamilies.Rotation next) {
        var access = tokens.issue(next.grant(), AuthorizationGrantType.REFRESH_TOKEN);
        audit.record("refresh", next.grant().realm(), next.grant().subject(),
                audit.application(next.grant().resource()), "success", null);
        return new OAuth2AccessTokenAuthenticationToken(client.getRegisteredClient(), client, access,
                new OAuth2RefreshToken(next.token(), access.getIssuedAt()));
    }
}
