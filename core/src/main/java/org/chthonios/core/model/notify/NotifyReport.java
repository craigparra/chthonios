package org.chthonios.core.model.notify;

import org.chthonios.core.model.user.Refusal;

import java.util.List;

/**
 * The outcome of a notification. {@code successful} is computed: there is at least one recipient, nothing was refused,
 * every recipient has an accepted delivery and no recipient's floor is unmet. Any value supplied for it is ignored.
 */
public record NotifyReport(boolean successful, List<RecipientReport> recipients, List<Refusal> refused) {
    /**
     * Copies the reports. The notification succeeded only if every recipient was reached as required and none was
     * refused.
     */
    public NotifyReport {
        recipients = copy(recipients);
        refused = copy(refused);
        successful = !recipients.isEmpty() && refused.isEmpty() && recipients.stream().allMatch(RecipientReport::reached)
                && recipients.stream().noneMatch(RecipientReport::floorUnmet);
    }

    private static <E> List<E> copy(List<E> source) {
        if (source == null) return List.of();
        for (E element : source) {
            if (element == null) throw new IllegalArgumentException("Missing report entry");
        }
        return List.copyOf(source);
    }

    @Override public String toString() {
        return "NotifyReport[successful=" + successful + ", recipients=" + recipients.size() + ", refused="
                + refused.size() + "]";
    }
}
