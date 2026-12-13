package org.chthonios.iam.realm.user;

/**
 * A user source could not be asked. It does not mean the user is unknown or the password is wrong.
 *
 * @since 1.0.0
 */
public class SourceUnavailableException extends RuntimeException {

    /**
     * @param message what could not be reached
     */
    public SourceUnavailableException(String message) {
        super(message);
    }

    /**
     * @param message what could not be reached
     * @param cause   why
     */
    public SourceUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
