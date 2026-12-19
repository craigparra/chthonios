package org.chthonios.core.model.message;

import java.util.List;

/** Ordered results for one send. A refusal has no deliveries and is unsuccessful. */
public record DeliveryReport(boolean successful, List<DeliveryResult> deliveries) {
    /** Copies the results. Requires {@code successful} to agree with them. */
    public DeliveryReport {
        deliveries = List.copyOf(deliveries);
        boolean accepted = !deliveries.isEmpty() && deliveries.stream().allMatch(d -> "accepted".equals(d.status()));
        if (successful != accepted) throw new IllegalArgumentException("Inconsistent delivery report");
    }
}
