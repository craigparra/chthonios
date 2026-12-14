package org.chthonios.iam.realm.browser;

import java.time.Duration;

/**
 * @param idle    longest period between authenticated requests
 * @param maximum original lifetime, independent of activity
 * @since 1.0.0
 */
public record SessionPolicy(Duration idle, Duration maximum) {

    /** Browser session cookie defaults. */
    public static final SessionPolicy NORMAL = new SessionPolicy(Duration.ofMinutes(30), Duration.ofHours(12));

    /** Defaults for a persistent cookie when enabled and requested. */
    public static final SessionPolicy REMEMBERED = new SessionPolicy(Duration.ofDays(3), Duration.ofDays(7));

    /** Rejects incomplete or inconsistent settings at startup. */
    public SessionPolicy {
        if (idle == null || maximum == null || idle.toMillis() <= 0 || idle.compareTo(maximum) > 0) {
            throw new IllegalArgumentException("Browser sessions require 0 < idle <= maximum");
        }
    }
}
