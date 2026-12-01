package org.chthonios.iac.model.core;

import com.fasterxml.jackson.annotation.JsonCreator;

/**
 * Scoping mode for a {@link ResourceRule} within a {@link ResourceLogPolicyBinding}.
 *
 * <ul>
 *   <li>{@link #Kind} — the rule's policy applies to <em>all</em> resources of the matching kind (default).</li>
 *   <li>{@link #Resource} — the rule's policy applies only to the specifically named resources
 *       listed in {@link ResourceRule#getResourceNames()}.</li>
 * </ul>
 *
 * <p>Unlike other enums in this package, this enum supports case-insensitive YAML/JSON
 * deserialization via {@link #fromString(String)}.
 *
 * @since 3.1.0
 */
public enum ResourceRuleScope {
    /** Policy applies to all resources of the matching kind. */
    Kind,
    /** Policy applies only to specifically named resources. */
    Resource;

    /**
     * Case-insensitive factory so that YAML values {@code kind}, {@code Kind}, and {@code KIND}
     * all deserialise correctly.
     *
     * @param value the string value from YAML/JSON
     * @return the matching {@code ResourceRuleScope}, or {@code null} if the input is {@code null}
     * @throws IllegalArgumentException if the value does not match any scope
     */
    @JsonCreator
    public static ResourceRuleScope fromString(String value) {
        if (value == null) return null;
        for (ResourceRuleScope scope : values()) {
            if (scope.name().equalsIgnoreCase(value)) return scope;
        }
        throw new IllegalArgumentException("Unknown ResourceRuleScope: " + value);
    }
}
