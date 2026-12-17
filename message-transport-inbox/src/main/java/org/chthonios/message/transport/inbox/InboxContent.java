package org.chthonios.message.transport.inbox;

import org.chthonios.core.model.inbox.Notification;

import java.util.List;
import java.util.regex.Pattern;

/** Exact, realm-local targets in delivery order. Bare names and personal subjects are disjoint. */
public record InboxContent(List<String> to, Notification message) {
    private static final Pattern NAMED = Pattern.compile("[A-Za-z0-9_-][A-Za-z0-9_.-]*");

    public InboxContent {
        if (message == null || to == null || to.isEmpty() || !to.stream().allMatch(InboxContent::valid)) {
            throw new IllegalArgumentException("Invalid inbox delivery");
        }
        to = to.stream().distinct().toList();
    }

    private static boolean valid(String target) {
        if (target == null) return false;
        if (!target.startsWith("user:")) return NAMED.matcher(target).matches();
        String subject = target.substring(5);
        return !subject.isBlank() && subject.equals(subject.strip()) && !subject.contains(":")
                && subject.chars().noneMatch(Character::isISOControl);
    }

    @Override public String toString() { return "InboxContent"; }
}
