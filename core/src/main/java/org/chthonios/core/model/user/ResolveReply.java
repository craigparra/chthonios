package org.chthonios.core.model.user;

import java.time.Instant;
import java.util.List;

/**
 * A resolve request's outcome against the realm's snapshot at {@code snapshotAt}: each person once, the channels of
 * unexpanded groups, and what was refused. Absent lists are empty.
 */
public record ResolveReply(List<Recipient> recipients, List<GroupChannel> channels, List<Refusal> refused,
                           Instant snapshotAt, boolean stale) {
    /** Copies the results. */
    public ResolveReply {
        recipients = recipients == null ? List.of() : List.copyOf(recipients);
        channels = channels == null ? List.of() : List.copyOf(channels);
        refused = refused == null ? List.of() : List.copyOf(refused);
    }
}
