package org.chthonios.message.transport.inbox;

import org.chthonios.core.model.inbox.InboxTargets;
import org.chthonios.core.model.inbox.Notification;

import java.util.List;

/** Exact, realm-local targets in delivery order. Bare names and personal subjects are disjoint. */
public record InboxContent(List<String> to, Notification message) {
    /** Requires a message and valid inboxes, and removes repeated ones. */
    public InboxContent {
        if (message == null || to == null || to.isEmpty() || !to.stream().allMatch(InboxContent::valid)) {
            throw new IllegalArgumentException("Invalid inbox delivery");
        }
        to = to.stream().distinct().toList();
    }

    private static boolean valid(String target) {
        return target != null && target.startsWith("user:")
                ? InboxTargets.isUser(target.substring(5)) : InboxTargets.isNamed(target);
    }

    @Override public String toString() { return "InboxContent"; }
}
