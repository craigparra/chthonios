package org.chthonios.iam.realm.oauth;

import org.chthonios.iam.realm.RealmContext;
import org.chthonios.iam.realm.access.RealmClient;
import org.chthonios.iam.realm.user.RealmUser;
import org.chthonios.iam.realm.web.OAuthErrors;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.settings.ClientSettings;
import org.springframework.security.oauth2.server.authorization.settings.TokenSettings;

import java.time.Duration;
import java.util.Optional;

/**
 * The current realm's clients as Spring wants them. Spring also needs a client for an account that swaps its password
 * for a token, so one is made up for it. Public registrations have their own prefix. Their IDs never
 * represent users. No username contains {@code :}, so it cannot be confused with a prefixed ID.
 *
 * @since 1.0.0
 */
class RealmClients implements RegisteredClientRepository {

    private static final String CLIENT_PREFIX = "client:";
    private static final String REGISTRATION = "realm-client";

    // Long enough for a service to pass on at once, and too short to be worth keeping.
    private static final Duration ACTING_TTL = Duration.ofSeconds(10);

    private final TokenSettings tokens;
    private final InteractiveClients interactive;

    /**
     * @param interactive the public registrations
     * @param accessTokenTtl how long an access token lasts
     */
    RealmClients(Duration accessTokenTtl, InteractiveClients interactive) {
        this.interactive = interactive;
        this.tokens = TokenSettings.builder().accessTokenTimeToLive(accessTokenTtl).build();
    }

    /** Returns whether a client is public in the current realm. */
    boolean isPublic(String clientId) {
        return interactive.find(RealmContext.current().name(), clientId).isPresent();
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
        // The directory may have resolved a case variant or alias to the public ID.
        if (isPublic(user.username())) {
            throw OAuthErrors.refused(OAuth2ErrorCodes.INVALID_CLIENT);
        }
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
     * @param client a client that may act for users
     * @param user   the user it acts for
     * @return a client whose tokens are the user's, name the client as their authorized party and last 10 seconds
     */
    RegisteredClient actingFor(RealmClient client, RealmUser user) {
        return client(user.username(), client.clientId())
                .tokenSettings(TokenSettings.builder().accessTokenTimeToLive(ACTING_TTL).build()).build();
    }

    /**
     * @param subject the subject of a token
     * @return whether it is a registered client rather than a user
     */
    static boolean isClient(String subject) {
        return subject.startsWith(CLIENT_PREFIX);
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
        return interactive.find(RealmContext.current().name(), clientId)
                .orElseGet(() -> find(clientId).map(this::registered).orElse(null));
    }

    /** Answers for accounts too, because introspection asks for the client of any valid token. */
    @Override
    public RegisteredClient findById(String id) {
        if (id.startsWith(InteractiveClients.PUBLIC_PREFIX)) {
            return interactive.find(RealmContext.current().name(),
                    id.substring(InteractiveClients.PUBLIC_PREFIX.length())).orElse(null);
        }
        return client(id, isClient(id) ? id.substring(CLIENT_PREFIX.length()) : id).build();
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
