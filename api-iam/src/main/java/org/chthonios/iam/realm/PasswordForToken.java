package org.chthonios.iam.realm;

/**
 * Who may trade a username and password for a token.
 *
 * @since 1.0.0
 */
public enum PasswordForToken {
    /** Nobody: tokens come only from other grants. */
    NOBODY,
    /** Only service accounts. */
    SERVICE_ACCOUNTS,
    /** Every user. */
    EVERYONE
}
