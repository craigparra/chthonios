package org.chthonios.core.lang;

/**
 * <p>Exception thrown when access to a resource that is not found.</p>
 *
 * <p>Acts as HTTP 404 Not Found in non-api contexts.</p>
 *
 * @since 1.0.0
 */
public class ServiceUnavailableException extends Exception {


    /**
     * Constructs a {@link ServiceUnavailableException} with no detail message.
     */
    public ServiceUnavailableException() {
        super();
    }

    /**
     * Constructs a {@link ServiceUnavailableException} with the specified detail message.
     *
     * @param s the detail message
     */
    public ServiceUnavailableException(String s) {
        super(s);
    }

}
