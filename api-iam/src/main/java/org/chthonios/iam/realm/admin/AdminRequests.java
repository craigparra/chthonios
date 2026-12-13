package org.chthonios.iam.realm.admin;

import java.util.List;

/**
 * What an administrator sends.
 *
 * @since 1.0.0
 */
public final class AdminRequests {

    private AdminRequests() {
    }

    /**
     * A user to create or replace.
     *
     * @param password       the password, or null to keep the old one. A new user without one cannot use a password
     * @param serviceAccount whether the user is a service account; false when null
     * @param displayName    the name to show, or null for none
     * @param email          the email address, or null for none
     */
    public record UserRequest(String password, Boolean serviceAccount, String displayName, String email) {

        /** Leaves the password out, so logging this cannot leak it. */
        @Override
        public String toString() {
            return "UserRequest[serviceAccount=" + serviceAccount + "]";
        }
    }

    /**
     * A group to create or replace.
     *
     * @param members every user in it, from whichever source
     */
    public record GroupRequest(List<String> members) {
    }

    /**
     * A grant to create, for exactly one of {@code user} and {@code group}.
     *
     * @param user     the user it is for, from whichever source, or null
     * @param group    the group it is for, or null. {@code system:authenticated} is every user
     * @param audience the audience the scopes apply to
     * @param scopes   the scopes
     */
    public record GrantRequest(String user, String group, String audience, List<String> scopes) {
    }

    /**
     * A client to create or replace.
     *
     * @param audiences    the audiences it may ask for
     * @param scopes       the scopes it may ask for
     * @param actsForUsers whether it may get a token for any user it names; false when null
     */
    public record ClientRequest(List<String> audiences, List<String> scopes, Boolean actsForUsers) {
    }
}
