package org.chthonios.iam.realm.access;

import java.util.Set;

/**
 * Scopes for one audience, given to a user or to a group.
 *
 * @param user     the user the grant is for, or null when it is for a group
 * @param group    the group the grant is for, or null when it is for a user
 * @param audience the audience the scopes apply to
 * @param scopes   the scopes granted
 * @since 1.0.0
 */
public record Grant(String user, String group, String audience, Set<String> scopes) {

    /** Copies the scopes so a grant cannot change after it is made. */
    public Grant {
        scopes = Set.copyOf(scopes);
    }
}
