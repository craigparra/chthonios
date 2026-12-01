package org.chthonios.iac.model.core;

/**
 * IAC resource representing a resource log policy binding. A {@code ResourceLogPolicyBinding}
 * binds a set of resource rules to a named {@link ResourceLogPolicy}, causing matching resources
 * to be subject to that policy's retention settings.
 *
 * @since 1.0.0
 */
public class ResourceLogPolicyBinding extends Resource {

    /** Spec containing the rules and policy reference. */
    ResourceLogPolicyBindingSpec spec;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public ResourceLogPolicyBinding() {
    }

    /**
     * Constructs a {@code ResourceLogPolicyBinding} with the given metadata and spec.
     *
     * @param metadata the resource metadata
     * @param spec     the log policy binding spec
     */
    public ResourceLogPolicyBinding(ResourceMetadata metadata, ResourceLogPolicyBindingSpec spec) {
        super("iac.chthonios.org/v1", "ResourceLogPolicyBinding", metadata);
        this.spec = spec;
    }

    /**
     * Returns the log policy binding spec.
     *
     * @return the {@link ResourceLogPolicyBindingSpec} instance
     */
    @Override
    public ResourceLogPolicyBindingSpec getSpec() {
        return spec;
    }

    /**
     * Sets the log policy binding spec.
     *
     * @param spec the {@link ResourceLogPolicyBindingSpec} to set
     */
    public void setSpec(ResourceLogPolicyBindingSpec spec) {
        this.spec = spec;
    }
}
