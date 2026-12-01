package org.chthonios.core.lang;

/**
 * <p>Exception thrown when access to a resource is attempted by an authenticated request,
 * with insufficient privileges.</p>
 *
 * <p>Acts as HTTP 403 Forbidden (note the semantic difference to {@link UnauthenticatedAccessException}
 * in non-api contexts.</p>
 *
 * @since 1.0.0
 */
public class UnauthorisedAccessException extends Exception {


    /**
     * Constructs an {@link UnauthorisedAccessException} with no detail message.
     */
    public UnauthorisedAccessException() {
        super();
    }

    /**
     * Constructs an {@link UnauthorisedAccessException} with the specified detail message.
     *
     * @param s the detail message
     */
    public UnauthorisedAccessException(String s) {
        super(s);
    }

}
