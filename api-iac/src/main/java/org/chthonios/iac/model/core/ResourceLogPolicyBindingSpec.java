package org.chthonios.iac.model.core;

import java.util.List;

/**
 * Spec for a {@link ResourceLogPolicyBinding}, listing the resource rules that determine
 * which resources are bound, and a reference to the target {@link ResourceLogPolicy}.
 *
 * @since 1.0.0
 */
public class ResourceLogPolicyBindingSpec {

    /** The list of resource rules that identify the resources subject to this binding. */
    List<ResourceRule> rules;
    /** Reference to the {@link ResourceLogPolicy} to apply. */
    ResourceRef policyRef;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public ResourceLogPolicyBindingSpec() {
    }

    /**
     * Constructs a {@code ResourceLogPolicyBindingSpec} with the given rules and policy reference.
     *
     * @param rules     the resource rules
     * @param policyRef reference to the log policy
     */
    public ResourceLogPolicyBindingSpec(List<ResourceRule> rules, ResourceRef policyRef) {
        this.rules = rules;
        this.policyRef = policyRef;
    }

    /**
     * Returns the resource rules.
     *
     * @return the list of {@link ResourceRule} instances
     */
    public List<ResourceRule> getRules() {
        return rules;
    }

    /**
     * Sets the resource rules.
     *
     * @param rules the list of {@link ResourceRule} instances to set
     */
    public void setRules(List<ResourceRule> rules) {
        this.rules = rules;
    }

    /**
     * Returns the log policy reference.
     *
     * @return the {@link ResourceRef} pointing to the log policy
     */
    public ResourceRef getPolicyRef() {
        return policyRef;
    }

    /**
     * Sets the log policy reference.
     *
     * @param policyRef the {@link ResourceRef} to set
     */
    public void setPolicyRef(ResourceRef policyRef) {
        this.policyRef = policyRef;
    }

    @Override
    public String toString() {
        return "ResourceLogPolicyBindingSpec{" +
                "rules=" + rules +
                ", policyRef=" + policyRef +
                '}';
    }
}
