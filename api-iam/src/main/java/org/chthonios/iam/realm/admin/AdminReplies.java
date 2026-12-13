package org.chthonios.iam.realm.admin;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * What an administrator is shown. None of it holds a password or a hash, and only a secret that has just been made is
 * ever in a reply. In JSON, a field that is null is left out.
 *
 * @since 1.0.0
 */
public final class AdminReplies {

    private AdminReplies() {
    }

    /**
     * An entry that has been created or replaced.
     *
     * @param created whether there was none before
     * @param entry   the entry as it is now
     * @param <T>     the kind of entry
     */
    record Saved<T>(boolean created, T entry) {
    }

    /**
     * A user.
     *
     * @param username       the name, as it was first written
     * @param serviceAccount whether the user is a service account
     * @param displayName    the name to show, or null
     * @param email          the email address, or null
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AdminUser(String username, boolean serviceAccount, String displayName, String email) {
    }

    /**
     * A group.
     *
     * @param name    its name
     * @param members the users in it, in lower case and in order
     */
    public record AdminGroup(String name, List<String> members) {
    }

    /**
     * A grant, for a user or for a group.
     *
     * @param id       what it is deleted by
     * @param user     the user it is for, in lower case, or null
     * @param group    the group it is for, or null
     * @param audience the audience the scopes apply to
     * @param scopes   the scopes, in order
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AdminGrant(long id, String user, String group, String audience, List<String> scopes) {
    }

    /**
     * A client.
     *
     * @param clientId     its ID
     * @param audiences    the audiences it may ask for, in order
     * @param scopes       the scopes it may ask for, in order
     * @param actsForUsers whether it may get a token for any user it names
     * @param secret       its secret, only in the reply that creates it; otherwise null
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AdminClient(String clientId, List<String> audiences, List<String> scopes, boolean actsForUsers,
                              String secret) {

        /** Leaves the secret out, so logging this cannot leak it. */
        @Override
        public String toString() {
            return "AdminClient[clientId=" + clientId + ", audiences=" + audiences + ", scopes=" + scopes
                    + ", actsForUsers=" + actsForUsers + "]";
        }
    }

    /**
     * A client's new secret.
     *
     * @param clientId the client's ID
     * @param secret   the secret, which is not shown again
     */
    public record AdminClientSecret(String clientId, String secret) {

        /** Leaves the secret out, so logging this cannot leak it. */
        @Override
        public String toString() {
            return "AdminClientSecret[clientId=" + clientId + "]";
        }
    }
}
