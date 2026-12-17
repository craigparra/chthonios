package org.chthonios.core.model.inbox;

import java.time.Instant;
import java.util.UUID;

/** Viewer is null for shared events. Events never hold notification content. */
public record InboxEvent(long sequence, String type, UUID messageId, String viewer, Instant at) {
    @Override public String toString() {
        return "InboxEvent[sequence=" + sequence + "]";
    }
}
