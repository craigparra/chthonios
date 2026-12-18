package org.chthonios.iam.realm.user;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Somewhere a realm's users come from: its configuration file, its database or a directory.
 *
 * @since 1.0.0
 */
public interface UserSource {

    /**
     * @return the name realms list this source under, such as {@code file}, {@code db} or {@code ldap}
     */
    String name();

    /**
     * Finds a user, whatever the capitals of the name.
     *
     * @param username the name to look for
     * @return the user, or empty when this source does not know them
     * @throws SourceUnavailableException when the source cannot say
     * @throws DuplicateUserException     when several of its users have this name
     */
    Optional<RealmUser> find(String username);

    /**
     * Checks a password.
     *
     * @param user     a user this source returned
     * @param password the password to check, never blank
     * @return true when it is the user's password
     * @throws SourceUnavailableException when the source cannot say
     */
    boolean passwordMatches(RealmUser user, String password);

    /**
     * The groups this source itself holds for the user. Groups kept in a realm's store are not included.
     *
     * @param user a user this source returned
     * @return the group names; empty when there are none
     * @throws SourceUnavailableException when the source cannot say
     */
    Set<String> groups(RealmUser user);

    /**
     * Every user this source knows, for the user directory. Only sources that IAM keeps, the configuration file and
     * the database, can list their users; a directory is read by the user directory itself.
     *
     * @return the users
     * @throws SourceUnavailableException    when the source cannot say
     * @throws UnsupportedOperationException when this source cannot list its users
     */
    default List<RealmUser> list() {
        throw new UnsupportedOperationException("The '" + name() + "' source cannot list its users");
    }
}
