package org.chthonios.iac.model.core;

/**
 * IAC resource representing a JSON/YAML schema definition. A {@code ResourceSchema} provides
 * a validation schema that can be referenced by {@link CustomResourceDefinition} resources to
 * validate incoming resource specs.
 *
 * @since 1.0.0
 */
public class ResourceSchema extends GlobalResource {

    /** Spec containing the schema type and definition. */
    public ResourceSchemaSpec spec;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public ResourceSchema() {
    }

    /**
     * Constructs a {@code ResourceSchema} with the given metadata and spec.
     *
     * @param metadata the global metadata for this resource
     * @param spec     the schema spec
     */
    public ResourceSchema(GlobalMetadata metadata, ResourceSchemaSpec spec) {
        super("iac.chthonios.org/v1", "ResourceSchema", metadata);
        this.metadata = metadata;
        this.spec = spec;
    }

    /**
     * Returns the schema spec.
     *
     * @return the {@link ResourceSchemaSpec} instance
     */
    @Override
    public ResourceSchemaSpec getSpec() {
        return spec;
    }

    /**
     * Sets the schema spec.
     *
     * @param spec the {@link ResourceSchemaSpec} to set
     */
    public void setSpec(ResourceSchemaSpec spec) {
        this.spec = spec;
    }
}
