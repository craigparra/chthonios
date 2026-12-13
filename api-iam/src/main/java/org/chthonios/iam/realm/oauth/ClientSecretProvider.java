package org.chthonios.iam.realm.oauth;

import org.chthonios.iam.realm.RealmContext;
import org.chthonios.iam.realm.user.PasswordHashes;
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

    private final RealmClients clients;

    ClientSecretProvider(RealmClients clients) {
        this.clients = clients;
    }

    @Override
    public Authentication authenticate(Authentication authentication) {
        OAuth2ClientAuthenticationToken claimed = (OAuth2ClientAuthenticationToken) authentication;
        String owner = "client '" + claimed.getName() + "' in realm '" + RealmContext.current().name() + "'";
        return clients.find(claimed.getName())
                .filter(client -> ((SentCredentials) claimed.getCredentials()).secrets().stream()
                        .anyMatch(secret -> PasswordHashes.matches(secret, client.secretHash(), owner)))
                .map(client -> new OAuth2ClientAuthenticationToken(clients.findByClientId(client.clientId()),
                        claimed.getClientAuthenticationMethod(), null))
                .orElseThrow(() -> OAuthErrors.refused(OAuth2ErrorCodes.INVALID_CLIENT));
    }

    @Override
    public boolean supports(Class<?> authentication) {
        return OAuth2ClientAuthenticationToken.class.isAssignableFrom(authentication);
    }
}
