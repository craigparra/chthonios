package org.chthonios.iac.model.core;

/**
 * IAC resource representing a named template. A {@code Template} resource stores a reusable
 * template definition (e.g. Freemarker, Mustache, or Velocity) that can be referenced by
 * other resources for content generation.
 *
 * @since 1.0.0
 */
public class Template extends Resource {

    /** Spec describing the template type, mode, content type, and definition body. */
    public TemplateSpec spec;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public Template() {
    }

    /**
     * Constructs a {@code Template} with the given metadata and spec.
     *
     * @param metadata the resource metadata
     * @param spec     the template spec
     */
    public Template(ResourceMetadata metadata, TemplateSpec spec) {
        super("iac.chthonios.org/v1", "Template", metadata);
        this.spec = spec;
    }

    /**
     * Returns the template spec.
     *
     * @return the {@link TemplateSpec} instance
     */
    @Override
    public TemplateSpec getSpec() {
        return spec;
    }

    /**
     * Sets the template spec.
     *
     * @param spec the {@link TemplateSpec} to set
     */
    public void setSpec(TemplateSpec spec) {
        this.spec = spec;
    }
}
