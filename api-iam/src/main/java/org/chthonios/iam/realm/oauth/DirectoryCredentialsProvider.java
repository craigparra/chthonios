package org.chthonios.iam.realm.oauth;

import org.chthonios.iam.realm.PasswordForToken;
import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.RealmContext;
import org.chthonios.iam.realm.user.RealmUser;
import org.chthonios.iam.realm.web.OAuthErrors;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientAuthenticationToken;

import java.util.Optional;

/**
 * Checks an account's password with the realm's user chain, if the realm lets that account swap it for a token. Every
 * refusal is the same, so a caller cannot learn which names exist.
 *
 * @since 1.0.0
 */
class DirectoryCredentialsProvider implements AuthenticationProvider {

    private final RealmClients clients;

    DirectoryCredentialsProvider(RealmClients clients) {
        this.clients = clients;
    }

    @Override
    public Authentication authenticate(Authentication authentication) {
        SentCredentials sent = ((DirectoryCredentials) authentication).sent();
        RealmUser user = account(RealmContext.current(), sent)
                .orElseThrow(() -> OAuthErrors.refused(OAuth2ErrorCodes.INVALID_CLIENT));
        return new OAuth2ClientAuthenticationToken(clients.account(user), sent.method(), null);
    }

    private static Optional<RealmUser> account(Realm realm, SentCredentials sent) {
        PasswordForToken allowed = realm.passwordForToken();
        if (allowed == PasswordForToken.NOBODY) {
            return Optional.empty();
        }
        return sent.ids().stream().map(realm.users()::find).flatMap(Optional::stream).findFirst()
                .filter(user -> allowed == PasswordForToken.EVERYONE || user.serviceAccount())
                .flatMap(user -> realm.users().authenticate(user.username(), sent.secrets()));
    }

    @Override
    public boolean supports(Class<?> authentication) {
        return DirectoryCredentials.class.isAssignableFrom(authentication);
    }
}
