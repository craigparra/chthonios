package org.chthonios.iam.realm;

import org.springframework.security.oauth2.server.authorization.context.AuthorizationServerContext;
import org.springframework.security.oauth2.server.authorization.context.AuthorizationServerContextHolder;
import org.springframework.security.oauth2.server.authorization.settings.AuthorizationServerSettings;

/**
 * The realm a request is for. It is the context from which Spring's endpoints take their issuer, so the issuer comes
 * from the realm's settings and never from the request's {@code Host} header.
 *
 * @param realm    the realm
 * @param settings the paths of the endpoints
 * @since 1.0.0
 */
public record RealmContext(Realm realm, AuthorizationServerSettings settings) implements AuthorizationServerContext {

    /**
     * @return the realm of the request this thread is serving
     * @throws IllegalStateException when the thread is not serving a request to a realm
     */
    public static Realm current() {
        if (AuthorizationServerContextHolder.getContext() instanceof RealmContext context) {
            return context.realm();
        }
        throw new IllegalStateException("This thread is not serving a request to a realm");
    }

    @Override
    public String getIssuer() {
        return realm.issuer();
    }

    @Override
    public AuthorizationServerSettings getAuthorizationServerSettings() {
        return settings;
    }
}
