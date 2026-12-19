package org.chthonios.iac.model.core;

import java.util.List;

/** A local selection under a single global policy. */
public class ResourcePublicationPolicyBindingSpec {
    private ResourceRef policyRef;
    private List<ResourceRule> rules;

    /** Creates an empty specification for deserialisation. */
    public ResourcePublicationPolicyBindingSpec() {}

    /** Creates a specification that applies a policy to the resources its rules match. */
    public ResourcePublicationPolicyBindingSpec(ResourceRef policyRef, List<ResourceRule> rules) {
        this.policyRef = policyRef;
        this.rules = rules;
    }

    public ResourceRef getPolicyRef() { return policyRef; }
    public void setPolicyRef(ResourceRef policyRef) { this.policyRef = policyRef; }
    public List<ResourceRule> getRules() { return rules; }
    public void setRules(List<ResourceRule> rules) { this.rules = rules; }
}
