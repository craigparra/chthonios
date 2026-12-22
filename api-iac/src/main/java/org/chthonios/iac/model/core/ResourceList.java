package org.chthonios.iac.model.core;

/**
 * IAC resource representing a paginated list of {@link Resource} items. Carries
 * {@link ResultListMetadata} with count, offset, and continuation info, and a
 * {@link ResourceListSpec} holding the actual items.
 *
 * @since 1.0.0
 */
public class ResourceList extends Resource {

    /** Metadata for the list, including pagination and count information. */
    public ResultListMetadata metadata;
    /** Spec containing the ordered list of resource items. */
    public ResourceListSpec spec;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public ResourceList() {
    }

    /**
     * Constructs a {@code ResourceList} with the given metadata and spec.
     *
     * @param metadata the list metadata
     * @param spec     the list spec containing items
     */
    public ResourceList(ResultListMetadata metadata, ResourceListSpec spec) {
        this.apiVersion = "iac.chthonios.org/v1";
        this.kind = "ResourceList";
        this.metadata = metadata;
        this.spec = spec;
    }

    /**
     * Returns the list metadata.
     *
     * @return the {@link ResultListMetadata} instance
     */
    @Override
    public ResultListMetadata getMetadata() {
        return metadata;
    }

    /**
     * Sets the list metadata.
     *
     * @param metadata the {@link ResultListMetadata} to set
     */
    public void setMetadata(ResultListMetadata metadata) {
        this.metadata = metadata;
    }

    /**
     * Returns the list spec.
     *
     * @return the {@link ResourceListSpec} instance
     */
    @Override
    public ResourceListSpec getSpec() {
        return spec;
    }

    /**
     * Sets the list spec.
     *
     * @param spec the {@link ResourceListSpec} to set
     */
    public void setSpec(ResourceListSpec spec) {
        this.spec = spec;
    }

    /**
     * Appends a single resource to this list and increments the count and size counters.
     *
     * @param resource the {@link Resource} to add
     */
    public void add(Resource resource) {
        this.spec.items.add(resource);
        this.metadata.count += 1;
        this.metadata.size += 1;
    }

    /**
     * Appends the next page of a result to this list. The size grows by the page's size, and this list
     * continues only if that page does.
     *
     * @param resources the {@link ResourceList} whose items are to be appended
     */
    public void add(ResourceList resources) {
        this.spec.items.addAll(resources.spec.items);
        this.metadata.size += resources.metadata.size;
        this.metadata.cont = resources.metadata.cont;
    }

    @Override
    public String toString() {
        return "ResourceList{" +
                "apiVersion='" + apiVersion + '\'' +
                ", kind='" + kind + '\'' +
                ", metadata=" + metadata +
                ", spec=" + spec +
                '}';
    }
}
