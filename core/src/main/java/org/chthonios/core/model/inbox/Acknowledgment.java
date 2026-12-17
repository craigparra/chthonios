package org.chthonios.core.model.inbox;

import java.time.Instant;

/** First acknowledgment, shared by all readers. */
public record Acknowledgment(String actor, Instant at) {
    @Override public String toString() {
        return "Acknowledgment[at=" + at + "]";
    }
}
