package org.chthonios.iac.model.core;

/**
 * IAC resource representing a message producer endpoint. A {@code Producer} resource wraps a
 * Camel URI that defines the destination to which messages are sent.
 *
 * @since 1.0.0
 */
public class Producer extends Resource {

    /** Spec containing the Camel endpoint URI. */
    protected ProducerSpec spec;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public Producer() {
    }

    /**
     * Constructs a {@code Producer} with the given metadata and spec.
     *
     * @param metadata the resource metadata
     * @param spec     the producer spec
     */
    public Producer(ResourceMetadata metadata, ProducerSpec spec) {
        super("iac.chthonios.org/v1", "Producer", metadata);
        this.spec = spec;
    }

    /**
     * Returns the producer spec.
     *
     * @return the {@link ProducerSpec} instance
     */
    @Override
    public ProducerSpec getSpec() {
        return spec;
    }

    /**
     * Sets the producer spec.
     *
     * @param spec the {@link ProducerSpec} to set
     */
    public void setSpec(ProducerSpec spec) {
        this.spec = spec;
    }
}
