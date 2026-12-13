package org.chthonios.iam.realm.access;

import java.util.Set;

/**
 * What a token may carry: the audiences it is for and the scopes it holds.
 *
 * @param audiences the audiences
 * @param scopes    the scopes, each given by at least one of the audiences
 * @since 1.0.0
 */
public record Access(Set<String> audiences, Set<String> scopes) {

    /** Copies the sets so the result cannot change after it is made. */
    public Access {
        audiences = Set.copyOf(audiences);
        scopes = Set.copyOf(scopes);
    }
}
