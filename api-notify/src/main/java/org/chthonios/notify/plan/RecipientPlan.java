package org.chthonios.notify.plan;

import org.chthonios.core.model.notify.Skip;

import java.util.List;
import java.util.Set;

/**
 * The channels to try for one recipient, a person ({@code subject}) or an unexpanded group ({@code group}). The first
 * channel is primary; the preference (or type defaults) come first, then any floor channels not already present.
 * {@code floor} is the severity's floor transports (empty when none); {@code floorUnmet} is true when no channel with a
 * floor transport could be planned.
 */
public record RecipientPlan(String subject, String group, List<PlannedChannel> channels, List<Skip> skipped,
                            boolean floorUnmet, Set<String> floor) {
    /** Copies the lists, keeping their order. */
    public RecipientPlan {
        channels = channels == null ? List.of() : List.copyOf(channels);
        skipped = skipped == null ? List.of() : List.copyOf(skipped);
        floor = floor == null ? Set.of() : java.util.Collections.unmodifiableSet(new java.util.LinkedHashSet<>(floor));
    }

    @Override public String toString() {
        return "RecipientPlan[channels=" + channels.size() + ", skipped=" + skipped.size() + ", floorUnmet=" + floorUnmet + "]";
    }
}
