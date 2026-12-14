package org.chthonios.iam.realm.oauth;

import org.chthonios.iam.realm.RealmContext;
import org.chthonios.iam.realm.access.RealmClient;
import org.chthonios.iam.realm.user.PasswordHashes;
import org.chthonios.iam.realm.web.OAuthErrors;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientAuthenticationToken;

/**
 * Checks a registered client's secret. Spring's own provider would accept a secret stored as plain text behind
 * {@code {noop}}, and would refuse one that {@code curl -u} sent without percent-encoding.
 *
 * @since 1.0.0
 */
class ClientSecretProvider implements AuthenticationProvider {

    /** The parameter that holds the client, as it was read from its store. */
    static final String CLIENT = "realm-client";

    private final RealmClients clients;

    ClientSecretProvider(RealmClients clients) {
        this.clients = clients;
    }

    @Override
    public Authentication authenticate(Authentication authentication) {
        OAuth2ClientAuthenticationToken claimed = (OAuth2ClientAuthenticationToken) authentication;
        RealmClient client = (RealmClient) claimed.getAdditionalParameters().get(CLIENT);
        String owner = "client '" + claimed.getName() + "' in realm '" + RealmContext.current().name() + "'";
        if (((SentCredentials) claimed.getCredentials()).secrets().stream()
                .noneMatch(secret -> PasswordHashes.matches(secret, client.secretHash(), owner))) {
            throw OAuthErrors.refused(OAuth2ErrorCodes.INVALID_CLIENT);
        }
        return new OAuth2ClientAuthenticationToken(clients.registered(client),
                claimed.getClientAuthenticationMethod(), null);
    }

    @Override
    public boolean supports(Class<?> authentication) {
        return OAuth2ClientAuthenticationToken.class.isAssignableFrom(authentication);
    }
}
