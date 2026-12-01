package org.chthonios.core.lang;

/**
 * <p>Exception thrown when access to a resource that is not found.</p>
 *
 * <p>Acts as HTTP 404 Not Found in non-api contexts.</p>
 *
 * @since 1.0.0
 */
public class ResourceNotFoundException extends Exception {


    /**
     * Constructs a {@link ResourceNotFoundException} with no detail message.
     */
    public ResourceNotFoundException() {
        super();
    }

    /**
     * Constructs a {@link ResourceNotFoundException} with the specified detail message.
     *
     * @param s the detail message
     */
    public ResourceNotFoundException(String s) {
        super(s);
    }

}
