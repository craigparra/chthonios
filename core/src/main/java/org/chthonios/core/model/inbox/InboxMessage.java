package org.chthonios.core.model.inbox;

import java.time.Instant;
import java.util.UUID;

/** Immutable delivery, including the verified service identity. */
public record InboxMessage(UUID id, long sequence, Notification notification, String source,
                           Instant created, Instant expires) {
    @Override public String toString() {
        return "InboxMessage[sequence=" + sequence + "]";
    }
}
