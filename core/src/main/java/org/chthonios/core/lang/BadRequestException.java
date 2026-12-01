package org.chthonios.core.lang;

/**
 * <p>Exception thrown when a request is malformed or otherwise invalid.</p>
 *
 * <p>Acts as a HTTP 400 Bad Request in non-api contexts.</p>
 *
 * @since 1.0.0
 */
public class BadRequestException extends Exception {


    /**
     * Constructs a {@link BadRequestException} with no detail message.
     */
    public BadRequestException() {
        super();
    }

    /**
     * Constructs a {@link BadRequestException} with the specified detail message.
     *
     * @param s the detail message
     */
    public BadRequestException(String s) {
        super(s);
    }

}
