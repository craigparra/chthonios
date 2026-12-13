package org.chthonios.iam.realm.access;

import java.util.Set;

/**
 * A client registered with a realm.
 *
 * @param clientId     the client's ID, which is also its {@code azp}
 * @param secretHash   the secret as a Spring {@code {id}hash} value, never the secret itself
 * @param audiences    the audiences the client may ask tokens for
 * @param scopes       the scopes the client may ask for
 * @param actsForUsers whether the client may get a token for any user it names, with itself as the actor
 * @since 1.0.0
 */
public record RealmClient(String clientId, String secretHash, Set<String> audiences, Set<String> scopes,
                          boolean actsForUsers) {

    /** Copies the sets so a client cannot change after it is made. */
    public RealmClient {
        audiences = Set.copyOf(audiences);
        scopes = Set.copyOf(scopes);
    }

    /** Leaves the secret hash out, so logging a client cannot leak it. */
    @Override
    public String toString() {
        return "RealmClient[clientId=" + clientId + ", audiences=" + audiences + ", scopes=" + scopes
                + ", actsForUsers=" + actsForUsers + "]";
    }
}
