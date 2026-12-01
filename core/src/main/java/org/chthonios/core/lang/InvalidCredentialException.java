package org.chthonios.core.lang;

/**
 * <p>Exception thrown when access to a resource is attempted with an unverifiable passphrase or
 * secret, that specifically does not include identity information (e.g. JWT) or act
 * as an identity lookup key (Bearer token).</p>
 *
 * <p>Acts as a HTTP 401 Unauthorised  in non-api contexts (note the semantic
 * differences with {@link UnauthorisedAccessException} and {@link UnauthenticatedAccessException}.</p>
 *
 * @since 1.0.0
 */
public class InvalidCredentialException extends Exception {


    /**
     * Constructs an {@link InvalidCredentialException} with no detail message.
     */
    public InvalidCredentialException() {
        super();
    }

    /**
     * Constructs an {@link InvalidCredentialException} with the specified detail message.
     *
     * @param s the detail message
     */
    public InvalidCredentialException(String s) {
        super(s);
    }

}
