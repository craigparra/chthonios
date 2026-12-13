package org.chthonios.iam.realm.oauth;

import org.chthonios.iam.realm.RealmContext;
import org.chthonios.iam.realm.access.RealmClient;
import org.chthonios.iam.realm.user.RealmUser;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.settings.ClientSettings;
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
    private static final String REGISTRATION = "realm-client";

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
        return client(user.username(), user.username()).build();
    }

    /**
     * @param client a client from the realm's stores
     * @return the same client for Spring, which carries the original so that a request reads it only once
     */
    RegisteredClient registered(RealmClient client) {
        return client(CLIENT_PREFIX + client.clientId(), client.clientId())
                .clientSettings(ClientSettings.builder().setting(REGISTRATION, client).build()).build();
    }

    /**
     * @param client a client that has signed in
     * @return the client as it was read from its store, or empty when it stands for an account
     */
    static Optional<RealmClient> registration(RegisteredClient client) {
        return Optional.ofNullable(client.getClientSettings().getSetting(REGISTRATION));
    }

    @Override
    public RegisteredClient findByClientId(String clientId) {
        return find(clientId).map(this::registered).orElse(null);
    }

    /** Answers for accounts too, because introspection asks for the client of any valid token. */
    @Override
    public RegisteredClient findById(String id) {
        return client(id, id.startsWith(CLIENT_PREFIX) ? id.substring(CLIENT_PREFIX.length()) : id).build();
    }

    /** Does nothing: clients are changed in their stores. */
    @Override
    public void save(RegisteredClient registeredClient) {
    }

    private RegisteredClient.Builder client(String id, String clientId) {
        return RegisteredClient.withId(id).clientId(clientId)
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_POST)
                .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
                .tokenSettings(tokens);
    }
}
