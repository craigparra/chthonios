package org.chthonios.iam.realm.user;

import org.chthonios.iam.realm.RealmProperties.DirectoryMapping;

import java.util.Set;
import java.util.function.Supplier;

/**
 * Stable directory mapping for an external registration.
 *
 * @since 1.0.0
 */
public final class LdapLink {
    private LdapLink() {}

    /**
     * The employee number pair requires an immutable, never-reassigned personnel number in both systems.
     * OIDC {@code sid} identifies a session and cannot substitute for Entra's on-premises SID.
     *
     * @param mapping configured stable claim and immutable attribute
     * @return whether the mapping is one of the supported identifier pairs
     */
    public static boolean valid(DirectoryMapping mapping) {
        if (mapping == null || mapping.claim() == null) {
            return false;
        }
        return switch (mapping.claim()) {
            case "onprem_sid" -> "objectSid".equalsIgnoreCase(mapping.attribute());
            case "employee_number" -> "employeeNumber".equalsIgnoreCase(mapping.attribute());
            default -> false;
        };
    }

    /** A directory user and a lookup of their groups. */
    record Match(RealmUser user, Supplier<Set<String>> groups) {}
}
