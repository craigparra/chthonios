package org.chthonios.core.model.inbox;

import java.util.regex.Pattern;

/** Shared syntax for realm-local inbox grants and delivery targets. */
public final class InboxTargets {
    private static final Pattern NAMED = Pattern.compile("[A-Za-z0-9_-][A-Za-z0-9_.-]*");

    private InboxTargets() {}

    /** A bare named inbox, including a named inbox literally called me. */
    public static boolean isNamed(String name) {
        return name != null && NAMED.matcher(name).matches();
    }

    /** An exact personal subject without the user: delivery prefix. */
    public static boolean isUser(String subject) {
        return subject != null && !subject.isBlank() && subject.equals(subject.strip()) && !subject.contains(":")
                && subject.chars().noneMatch(Character::isISOControl);
    }
}
