package org.chthonios.user.store;

import java.time.Instant;

/** A group's delivery channel on one link instance. The target is an address and is never logged. */
public record GroupLinkRecord(String realm, String group, String instance, String target, String assertedBy,
                              Instant assertedAt) {
    @Override
    public String toString() {
        return "GroupLinkRecord[realm=" + realm + ", group=" + group + ", instance=" + instance + "]";
    }
}
