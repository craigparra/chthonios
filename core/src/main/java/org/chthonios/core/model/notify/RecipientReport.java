package org.chthonios.core.model.notify;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * What happened for one recipient: a person ({@code subject}) or an unexpanded group ({@code group}), never both.
 * {@code floorUnmet} is true when the type's floor was not reached.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record RecipientReport(String subject, String group, List<DeliveryLine> deliveries, List<Skip> skipped,
                              boolean floorUnmet) {
    /** Requires either a subject or a group, and copies the results. */
    public RecipientReport {
        if ((subject == null) == (group == null)) {
            throw new IllegalArgumentException("A recipient is either a subject or a group");
        }
        deliveries = copy(deliveries);
        skipped = copy(skipped);
    }

    private static <E> List<E> copy(List<E> source) {
        if (source == null) return List.of();
        for (E element : source) {
            if (element == null) throw new IllegalArgumentException("Missing recipient entry");
        }
        return List.copyOf(source);
    }

    /** True when at least one delivery was accepted. */
    boolean reached() {
        return deliveries.stream().anyMatch(d -> "accepted".equals(d.status()));
    }

    @Override public String toString() {
        return "RecipientReport[deliveries=" + deliveries.size() + ", skipped=" + skipped + ", floorUnmet="
                + floorUnmet + "]";
    }
}
