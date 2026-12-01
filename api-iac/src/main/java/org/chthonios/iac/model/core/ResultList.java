package org.chthonios.iac.model.core;

/**
 * IAC resource representing a paginated list of arbitrary result objects. Carries
 * {@link ResultListMetadata} with count, offset, and continuation info, and a
 * {@link ResultListSpec} holding the actual items as {@code Object} instances.
 *
 * @since 1.0.0
 */
public class ResultList extends Resource {

    /** Metadata for the list, including pagination and count information. */
    public ResultListMetadata metadata;
    /** Spec containing the ordered list of result items. */
    public ResultListSpec spec;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public ResultList() {
    }

    /**
     * Constructs a {@code ResultList} with the given metadata and spec.
     *
     * @param metadata the list metadata
     * @param spec     the list spec containing items
     */
    public ResultList(ResultListMetadata metadata, ResultListSpec spec) {
        this.apiVersion = "iac.chthonios.org/v1";
        this.kind = "ResultList";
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
     * @return the {@link ResultListSpec} instance
     */
    @Override
    public ResultListSpec getSpec() {
        return spec;
    }

    /**
     * Sets the list spec.
     *
     * @param spec the {@link ResultListSpec} to set
     */
    public void setSpec(ResultListSpec spec) {
        this.spec = spec;
    }

    /**
     * Appends a single object to this result list and increments the count and size counters.
     *
     * @param object the result object to add
     */
    public void add(Object object) {
        this.spec.items.add(object);
        this.metadata.count += 1;
        this.metadata.size += 1;
    }

    /**
     * Appends all items from another {@code ResultList} into this list and adds the other
     * list's size to this list's size counter.
     *
     * @param objects the {@link ResultList} whose items are to be appended
     */
    public void add(ResultList objects) {
        this.spec.items.addAll(objects.spec.items);
        this.metadata.size += objects.metadata.size;
    }

    @Override
    public String toString() {
        return "ResultList{" +
                "apiVersion='" + apiVersion + '\'' +
                ", kind='" + kind + '\'' +
                ", metadata=" + metadata +
                ", spec=" + spec +
                '}';
    }
}
