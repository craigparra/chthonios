package org.chthonios.core.model.inbox;

import java.time.Instant;

/** Personal interaction times are null until set. Acknowledgment is shared. */
public record InboxView(InboxMessage message, Instant seenAt, Instant dismissedAt, Acknowledgment acknowledgment) {}
