package org.chthonios.iac.model.core;

/**
 * IAC resource representing an API group, which aggregates one or more versioned API paths
 * and the resource kinds accessible through each path.
 *
 * @since 1.0.0
 */
public class ApiGroup extends GlobalResource {

    /** Spec describing the API group versions and their exposed resources. */
    ApiGroupSpec spec;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public ApiGroup() {
    }

    /**
     * Constructs an {@code ApiGroup} with the given metadata and spec.
     *
     * @param metadata the global metadata for this resource
     * @param spec     the API group spec
     */
    public ApiGroup(GlobalMetadata metadata, ApiGroupSpec spec) {
        super("iac.chthonios.org/v1", "ApiGroup", metadata);
        this.spec = spec;
    }

    /**
     * Returns the API group spec.
     *
     * @return the {@link ApiGroupSpec} instance
     */
    @Override
    public ApiGroupSpec getSpec() {
        return spec;
    }

    /**
     * Sets the API group spec.
     *
     * @param spec the {@link ApiGroupSpec} to set
     */
    public void setSpec(ApiGroupSpec spec) {
        this.spec = spec;
    }
}
