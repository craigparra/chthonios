package org.chthonios.iam.realm.user;

/**
 * A user as a source knows them.
 *
 * @param username       the source's own spelling of the name, which tokens use
 * @param source         the name of the source that knows the user
 * @param serviceAccount whether the user is a service account rather than a person
 * @param displayName    the name to show, or null
 * @param email          the email address, or null
 * @param id             what tells this user from a later one of the same name, or null when the source keeps none:
 *                       a {@code db} user's generated ID, or {@code file:} and the name for a {@code file} user
 * @since 1.0.0
 */
public record RealmUser(String username, String source, boolean serviceAccount, String displayName, String email,
                        String id) {

    /** A user whose source keeps no ID. */
    public RealmUser(String username, String source, boolean serviceAccount, String displayName, String email) {
        this(username, source, serviceAccount, displayName, email, null);
    }
}
