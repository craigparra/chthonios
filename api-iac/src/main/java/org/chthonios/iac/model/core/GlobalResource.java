package org.chthonios.iac.model.core;

/**
 * Base class for all cluster-scoped (global) IAC resources. Global resources use
 * {@link GlobalMetadata} instead of {@link ResourceMetadata} and do not belong to any namespace.
 *
 * @since 1.0.0
 */
public class GlobalResource extends Resource {

    /** Global metadata without namespace; overrides the parent {@code metadata} field. */
    public GlobalMetadata metadata;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public GlobalResource() {
    }

    /**
     * Constructs a {@code GlobalResource} with the given API version, kind, and global metadata.
     *
     * @param apiVersion the API version string
     * @param kind       the resource kind
     * @param metadata   the global metadata for this resource
     */
    public GlobalResource(String apiVersion, String kind, GlobalMetadata metadata) {
        super(apiVersion, kind, null);
        this.metadata = metadata;
    }

    /**
     * Returns the global metadata.
     *
     * @return the {@link GlobalMetadata} instance
     */
    @Override
    public GlobalMetadata getMetadata() {
        return metadata;
    }

    /**
     * Sets the global metadata.
     *
     * @param metadata the {@link GlobalMetadata} to set
     */
    public void setMetadata(GlobalMetadata metadata) {
        this.metadata = metadata;
    }
}
