package org.chthonios.iac.model.core;

/**
 * IAC resource representing a resource index policy. A {@code ResourceIndexPolicy} defines the
 * indexing rules applied to resources when they are stored, enabling efficient lookup by
 * computed index columns.
 *
 * @since 1.0.0
 */
public class ResourceIndexPolicy extends GlobalResource {

    /** Spec describing the index policy items. */
    ResourceIndexPolicySpec spec;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public ResourceIndexPolicy() {
    }

    /**
     * Constructs a {@code ResourceIndexPolicy} with the given global metadata and spec.
     *
     * @param metadata the global metadata for this resource
     * @param spec     the index policy spec
     */
    public ResourceIndexPolicy(GlobalMetadata metadata, ResourceIndexPolicySpec spec) {
        super("iac.chthonios.org/v1", "ResourceLogPolicy", metadata);
        this.spec = spec;
    }

    /**
     * Returns the index policy spec.
     *
     * @return the {@link ResourceIndexPolicySpec} instance
     */
    @Override
    public ResourceIndexPolicySpec getSpec() {
        return spec;
    }

    /**
     * Sets the index policy spec.
     *
     * @param spec the {@link ResourceIndexPolicySpec} to set
     */
    public void setSpec(ResourceIndexPolicySpec spec) {
        this.spec = spec;
    }
}
