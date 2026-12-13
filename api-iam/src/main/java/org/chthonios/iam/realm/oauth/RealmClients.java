package org.chthonios.iam.realm.oauth;

import org.chthonios.iam.realm.RealmContext;
import org.chthonios.iam.realm.access.RealmClient;
import org.chthonios.iam.realm.user.RealmUser;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.settings.TokenSettings;

import java.time.Duration;
import java.util.Optional;

/**
 * The current realm's clients as Spring wants them. Spring also needs a client for an account that swaps its password
 * for a token, so one is made up for it. In both, the {@code id} is the subject of the tokens it gets:
 * {@code client:} and the client's ID, or the username. No username contains {@code :}, so the two cannot be confused.
 *
 * @since 1.0.0
 */
class RealmClients implements RegisteredClientRepository {

    private static final String CLIENT_PREFIX = "client:";

    private final TokenSettings tokens;

    /**
     * @param accessTokenTtl how long an access token lasts
     */
    RealmClients(Duration accessTokenTtl) {
        this.tokens = TokenSettings.builder().accessTokenTimeToLive(accessTokenTtl).build();
    }

    /**
     * Finds a client registered with the current realm. When several stores hold it the first wins, which is the file.
     *
     * @param clientId the client's ID
     * @return the client, or empty when it is not registered
     */
    Optional<RealmClient> find(String clientId) {
        return RealmContext.current().stores().stream().map(store -> store.client(clientId))
                .flatMap(Optional::stream).findFirst();
    }

    /**
     * @param user a user whose password has been checked
     * @return a client that stands for the user
     */
    RegisteredClient account(RealmUser user) {
        return client(user.username(), user.username());
    }

    /**
     * @param client a client from this repository
     * @return true when it stands for an account rather than a registered client
     */
    static boolean isAccount(RegisteredClient client) {
        return !client.getId().startsWith(CLIENT_PREFIX);
    }

    @Override
    public RegisteredClient findByClientId(String clientId) {
        return find(clientId).map(client -> client(CLIENT_PREFIX + clientId, clientId)).orElse(null);
    }

    /** Answers for accounts too, because introspection asks for the client of any valid token. */
    @Override
    public RegisteredClient findById(String id) {
        return client(id, id.startsWith(CLIENT_PREFIX) ? id.substring(CLIENT_PREFIX.length()) : id);
    }

    /** Does nothing: clients are changed in their stores. */
    @Override
    public void save(RegisteredClient registeredClient) {
    }

    private RegisteredClient client(String id, String clientId) {
        return RegisteredClient.withId(id).clientId(clientId)
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_POST)
                .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
                .tokenSettings(tokens).build();
    }
}
