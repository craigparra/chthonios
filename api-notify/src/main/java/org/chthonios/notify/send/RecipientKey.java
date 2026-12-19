package org.chthonios.notify.send;

import org.chthonios.notify.plan.RecipientPlan;

/** A recipient's identity, as in {@link RecipientPlan}: a person ({@code subject}) or an unexpanded group. */
public record RecipientKey(String subject, String group) {
    /** Requires either a subject or a group, but not both. */
    public RecipientKey {
        if ((subject == null) == (group == null)) {
            throw new IllegalArgumentException("A recipient is either a subject or a group");
        }
    }

    /** Returns the key of a plan's recipient. */
    static RecipientKey of(RecipientPlan plan) {
        return new RecipientKey(plan.subject(), plan.group());
    }

    /** Subjects and group names are not logged. */
    @Override public String toString() {
        return "RecipientKey[" + (subject != null ? "subject" : "group") + "]";
    }
}
