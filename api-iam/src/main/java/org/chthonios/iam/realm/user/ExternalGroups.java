package org.chthonios.iam.realm.user;

import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Reads a single provider's memberships before any local groups are added.
 *
 * @since 1.0.0
 */
@FunctionalInterface
public interface ExternalGroups {

    /**
     * @param user linked identity
     * @return verified memberships
     */
    Set<String> load(LinkedUser user);

    /**
     * @param name group name or immutable ID
     * @return whether the value can name a group within one realm
     */
    static boolean valid(String name) {
        return name != null && !name.isBlank() && name.equals(name.strip()) && !name.contains(":")
                && name.chars().noneMatch(Character::isISOControl);
    }

    /**
     * @param claims validated identity token claims
     * @param name authoritative group claim
     * @return immutable, complete memberships
     */
    static Set<String> snapshot(Map<String, Object> claims, String name) {
        if (claims.containsKey("hasgroups") || claims.containsKey("_claim_sources")
                || claims.containsKey("_claim_names") || !(claims.get(name) instanceof Collection<?> values)) {
            throw new ProviderAdmission.Denied();
        }
        var groups = new HashSet<String>();
        for (var value : values) {
            if (!(value instanceof String group) || !valid(group)) {
                throw new ProviderAdmission.Denied();
            }
            groups.add(group);
        }
        return Set.copyOf(groups);
    }
}
