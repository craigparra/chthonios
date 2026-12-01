package org.chthonios.iac.model.core;

/**
 * IAC resource representing a Custom Resource Definition (CRD). A CRD registers a new resource
 * kind with the IAC platform, declaring its API version, kind name, optional aliases, allowed
 * verbs, validation schema, and advice intercepts.
 *
 * @since 1.0.0
 */
public class CustomResourceDefinition extends Resource {

    /** Spec containing the CRD registration parameters. */
    protected CustomResourceDefinitionSpec spec;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public CustomResourceDefinition() {
    }

    /**
     * Constructs a {@code CustomResourceDefinition} with the given metadata and spec.
     *
     * @param metadata the resource metadata
     * @param spec     the CRD spec
     */
    public CustomResourceDefinition(ResourceMetadata metadata, CustomResourceDefinitionSpec spec) {
        super("iac.chthonios.org/v1", "CustomResourceDefinition", metadata);
        this.spec = spec;
    }

    /**
     * Returns the CRD spec.
     *
     * @return the {@link CustomResourceDefinitionSpec} instance
     */
    @Override
    public CustomResourceDefinitionSpec getSpec() {
        return spec;
    }

    /**
     * Sets the CRD spec.
     *
     * @param spec the {@link CustomResourceDefinitionSpec} to set
     */
    public void setSpec(CustomResourceDefinitionSpec spec) {
        this.spec = spec;
    }
}
