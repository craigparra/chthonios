package org.chthonios.iac.lang;

/**
 * Checked exception thrown when a resource indexing operation fails. This exception is raised
 * when the IAC platform encounters an error while computing or storing computed index values
 * for a resource, such as an expression evaluation failure or a database write error.
 *
 * @since 1.0.0
 */
public class ResourceIndexingException extends Exception {

    /**
     * Constructs a {@code ResourceIndexingException} with no detail message.
     */
    public ResourceIndexingException() {
        super();
    }

    /**
     * Constructs a {@code ResourceIndexingException} with the given detail message.
     *
     * @param s the detail message
     */
    public ResourceIndexingException(String s) {
        super(s);
    }

}
