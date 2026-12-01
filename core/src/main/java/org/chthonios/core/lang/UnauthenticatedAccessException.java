package org.chthonios.core.lang;
/**
 * <p>Exception thrown when access to a resource is attempted by an unverifiable requester.</p>
 *
 * <p>Acts as a HTTP 401 Unauthorised (note the semantic difference with {@link UnauthorisedAccessException}
 * in non-api contexts.</p>
 *
 * @since 1.0.0
 */
public class UnauthenticatedAccessException extends Exception {


    /**
     * Constructs an {@link UnauthenticatedAccessException} with no detail message.
     */
    public UnauthenticatedAccessException() {
        super();
    }

    /**
     * Constructs an {@link UnauthenticatedAccessException} with the specified detail message.
     *
     * @param s the detail message
     */
    public UnauthenticatedAccessException(String s) {
        super(s);
    }

}
