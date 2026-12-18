package org.chthonios.user.spi.link;

/** A link provider could not be read. The message must not carry external IDs, tokens or provider responses. */
public class LinkUnavailableException extends Exception {
    public LinkUnavailableException(String message) { super(message); }
    public LinkUnavailableException(String message, Throwable cause) { super(message, cause); }
}
