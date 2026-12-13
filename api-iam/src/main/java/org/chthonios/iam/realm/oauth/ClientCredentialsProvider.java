package org.chthonios.iam.realm.oauth;

import org.chthonios.iam.realm.RealmContext;
import org.chthonios.iam.realm.access.Access;
import org.chthonios.iam.realm.access.AccessService;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2Token;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientCredentialsAuthenticationProvider;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientCredentialsAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenGenerator;

import java.util.Arrays;
import java.util.Map;
import java.util.Set;

/**
 * The client credentials grant, for registered clients and for accounts. It works out the audiences and scopes and
 * leaves the rest to Spring.
 *
 * @since 1.0.0
 */
class ClientCredentialsProvider implements AuthenticationProvider {

    private static final String RESOURCE = "resource";

    private final AccessService access;
    private final RealmClients clients;
    private final OAuth2ClientCredentialsAuthenticationProvider spring;

    ClientCredentialsProvider(AccessService access, RealmClients clients, OAuth2AuthorizationService authorizations,
                              OAuth2TokenGenerator<? extends OAuth2Token> tokens) {
        this.access = access;
        this.clients = clients;
        this.spring = new OAuth2ClientCredentialsAuthenticationProvider(authorizations, tokens);
        // Spring would compare the scopes with the registered client's, which are not where grants are kept.
        this.spring.setAuthenticationValidator(context -> { });
    }

    @Override
    public Authentication authenticate(Authentication authentication) {
        OAuth2ClientCredentialsAuthenticationToken request = (OAuth2ClientCredentialsAuthenticationToken) authentication;
        if (!(request.getPrincipal() instanceof OAuth2ClientAuthenticationToken caller) || !caller.isAuthenticated()) {
            throw OAuthErrors.refused(OAuth2ErrorCodes.INVALID_CLIENT);
        }
        Access given = access(caller.getRegisteredClient(), request.getScopes(), resources(request));
        // A new request leaves out everything else that was sent, such as a DPoP proof, which would bind the token.
        return spring.authenticate(new OAuth2ClientCredentialsAuthenticationToken(caller, given.scopes(),
                Map.of(AccessTokenClaims.ACCESS, given)));
    }

    private Access access(RegisteredClient client, Set<String> scopes, Set<String> audiences) {
        if (RealmClients.isAccount(client)) {
            return access.forUser(RealmContext.current(), client.getClientId(), scopes, audiences);
        }
        return access.forClient(clients.find(client.getClientId())
                .orElseThrow(() -> OAuthErrors.refused(OAuth2ErrorCodes.INVALID_CLIENT)), scopes, audiences);
    }

    private static Set<String> resources(OAuth2ClientCredentialsAuthenticationToken request) {
        return switch (request.getAdditionalParameters().get(RESOURCE)) {
            case null -> Set.of();
            case String[] several -> Set.copyOf(Arrays.asList(several));
            case Object one -> Set.of(one.toString());
        };
    }

    @Override
    public boolean supports(Class<?> authentication) {
        return OAuth2ClientCredentialsAuthenticationToken.class.isAssignableFrom(authentication);
    }
}
