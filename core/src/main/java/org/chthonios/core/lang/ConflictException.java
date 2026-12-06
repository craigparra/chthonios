package org.chthonios.core.lang;

/**
 * <p>Exception thrown when a resource collision or conflict is detected,
 * eg optimistic lock failure.</p>
 *
 * <p>Acts as a HTTP 409 Conflict in non-api contexts.</p>
 *
 * @since 1.0.0
 */
public class ConflictException extends Exception {


    /**
     * Constructs a {@link ConflictException} with no detail message.
     */
    public ConflictException() {
        super();
    }

    /**
     * Constructs a {@link ConflictException} with the specified detail message.
     *
     * @param s the detail message
     */
    public ConflictException(String s) {
        super(s);
    }

}
