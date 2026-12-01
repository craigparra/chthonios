package org.chthonios.iac.model.rbac;

import org.chthonios.iac.model.core.ResourceRule;

import java.util.List;

/**
 * Spec for a {@link Role} resource, listing the resource access rules that define the
 * permissions granted by this role.
 *
 * @since 1.0.0
 */
public class RoleSpec {

    /** The list of resource access rules granted by this role. */
    List<ResourceRule> rules;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public RoleSpec() {
    }

    /**
     * Constructs a {@code RoleSpec} with the given list of rules.
     *
     * @param rules the list of {@link ResourceRule} instances
     */
    public RoleSpec(List<ResourceRule> rules) {
        this.rules = rules;
    }

    /**
     * Returns the list of resource access rules.
     *
     * @return the list of {@link ResourceRule} instances
     */
    public List<ResourceRule> getRules() {
        return rules;
    }

    /**
     * Sets the list of resource access rules.
     *
     * @param rules the list of {@link ResourceRule} instances to set
     */
    public void setRules(List<ResourceRule> rules) {
        this.rules = rules;
    }

    @Override
    public String toString() {
        return "RoleSpec{" +
                "rules=" + rules +
                '}';
    }
}
