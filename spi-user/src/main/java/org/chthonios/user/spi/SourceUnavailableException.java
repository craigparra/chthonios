package org.chthonios.user.spi;

/** A source could not be read. The message must not carry directory data, addresses or credentials. */
public class SourceUnavailableException extends Exception {
    /** Creates the failure with a message. */
    public SourceUnavailableException(String message) { super(message); }
    /** Creates the failure with a message and its cause. */
    public SourceUnavailableException(String message, Throwable cause) { super(message, cause); }
}
