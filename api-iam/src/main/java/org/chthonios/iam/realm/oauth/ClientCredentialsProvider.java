package org.chthonios.iam.realm.oauth;

import org.chthonios.iam.realm.RealmContext;
import org.chthonios.iam.realm.access.Access;
import org.chthonios.iam.realm.access.AccessService;
import org.chthonios.iam.realm.web.OAuthErrors;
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

import java.time.Duration;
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

    static final String TOKEN_LIFETIME = "token_lifetime";

    private static final String RESOURCE = "resource";

    private final AccessService access;
    private final Duration maximumLifetime;
    private final OAuth2ClientCredentialsAuthenticationProvider spring;

    ClientCredentialsProvider(AccessService access, OAuth2AuthorizationService authorizations,
                              OAuth2TokenGenerator<? extends OAuth2Token> tokens, Duration maximumLifetime) {
        this.access = access;
        this.maximumLifetime = maximumLifetime;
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
        Duration lifetime = lifetime(request.getAdditionalParameters().get(TOKEN_LIFETIME));
        Access given = access(caller.getRegisteredClient(), request.getScopes(), resources(request));
        // A new request leaves out everything else that was sent, such as a DPoP proof, which would bind the token.
        return spring.authenticate(new OAuth2ClientCredentialsAuthenticationToken(caller, given.scopes(),
                Map.of(AccessTokenClaims.ACCESS, given, TOKEN_LIFETIME, lifetime)));
    }

    // Spring gives a repeated field as a String array. Only a single whole number of seconds is valid.
    private Duration lifetime(Object value) {
        if (value == null) {
            return maximumLifetime;
        }
        if (value instanceof String text && text.matches("[0-9]+")) {
            try {
                long seconds = Long.parseLong(text);
                if (seconds >= 1 && seconds <= maximumLifetime.toSeconds()) {
                    return Duration.ofSeconds(seconds);
                }
            } catch (NumberFormatException ignored) {
                // More seconds than fit in a long.
            }
        }
        throw OAuthErrors.refused(OAuth2ErrorCodes.INVALID_REQUEST);
    }

    private Access access(RegisteredClient client, Set<String> scopes, Set<String> audiences) {
        return RealmClients.registration(client)
                .map(registered -> access.forClient(registered, scopes, audiences))
                .orElseGet(() -> access.forUser(RealmContext.current(), client.getClientId(), scopes, audiences));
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
