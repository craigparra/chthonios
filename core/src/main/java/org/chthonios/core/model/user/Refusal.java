package org.chthonios.core.model.user;

/** A user or group in a resolve request that will not be notified, as the request named it, and why. */
public record Refusal(String name, String reason) {
    /** The realm's snapshot has no such subject or group. */
    public static final String UNKNOWN = "unknown";
    /** The subject is a service or privileged account. */
    public static final String NOT_A_PERSON = "not-a-person";
    /** The expanded group has more members than the member limit. */
    public static final String TOO_MANY_MEMBERS = "too-many-members";
    /** The unexpanded group has no mail and no channel. */
    public static final String NO_CHANNEL = "no-channel";
}
