package org.chthonios.iam.realm.access;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * File or database storage of the groups, grants and clients of a realm. It applies to users of every source,
 * so a group held here can list a user the directory knows.
 *
 * @since 1.0.0
 */
public interface RealmStore {

    /**
     * Groups that list the user as a member.
     *
     * @param username the user, whatever the capitals
     * @return the group names; empty when there are none
     */
    Set<String> groupsListing(String username);

    /**
     * Grants that apply to a user, directly or through a group.
     *
     * @param username the user, whatever the capitals
     * @param groups   every group the user is in, from any source
     * @return the grants; empty when there are none
     */
    List<Grant> grants(String username, Set<String> groups);

    /**
     * Finds a registered client.
     *
     * @param clientId the client's ID, which is case sensitive
     * @return the client, or empty when it is not registered here
     */
    Optional<RealmClient> client(String clientId);
}
