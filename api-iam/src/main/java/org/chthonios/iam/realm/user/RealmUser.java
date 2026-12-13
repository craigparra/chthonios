package org.chthonios.iam.realm.user;

/**
 * A user as a source knows them.
 *
 * @param username       the source's own spelling of the name, which tokens use
 * @param source         the name of the source that knows the user
 * @param serviceAccount whether the user is a service account rather than a person
 * @param displayName    the name to show, or null
 * @param email          the email address, or null
 * @since 1.0.0
 */
public record RealmUser(String username, String source, boolean serviceAccount, String displayName, String email) {
}
