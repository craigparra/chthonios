package org.chthonios.iac.model.core;

/**
 * Enumeration of event severity types used to classify {@link Event} resources recorded
 * during IAC resource lifecycle operations.
 *
 * @since 1.0.0
 */
public enum EventType {
    /** A routine informational event. */
    Normal,
    /** An event indicating a potential issue or degraded condition. */
    Warning,
    /** An event indicating a failure or error condition. */
    Error
}
