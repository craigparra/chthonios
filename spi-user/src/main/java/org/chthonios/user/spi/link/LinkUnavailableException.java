package org.chthonios.user.spi.link;

/** A link provider could not be read. The message must not carry external IDs, tokens or provider responses. */
public class LinkUnavailableException extends Exception {
    /** Creates the failure with a message. */
    public LinkUnavailableException(String message) { super(message); }
    /** Creates the failure with a message and its cause. */
    public LinkUnavailableException(String message, Throwable cause) { super(message, cause); }
}
