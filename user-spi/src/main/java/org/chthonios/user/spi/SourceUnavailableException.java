package org.chthonios.user.spi;

/** A source could not be read. The message must not carry directory data, addresses or credentials. */
public class SourceUnavailableException extends Exception {
    public SourceUnavailableException(String message) { super(message); }
    public SourceUnavailableException(String message, Throwable cause) { super(message, cause); }
}
