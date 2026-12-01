package org.chthonios.iac.model.core;

/**
 * Spec for a {@link Producer} resource, holding the Camel endpoint URI that the producer sends
 * messages to.
 *
 * @since 1.0.0
 */
public class ProducerSpec {

    /** The Camel endpoint URI, e.g. {@code activemq:topic:my-topic}. */
    private String uri;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public ProducerSpec() {
    }

    /**
     * Constructs a {@code ProducerSpec} with the given Camel endpoint URI.
     *
     * @param uri the Camel endpoint URI
     */
    public ProducerSpec(String uri) {
        this.uri = uri;
    }

    /**
     * Returns the Camel endpoint URI.
     *
     * @return the URI string
     */
    public String getUri() {
        return uri;
    }

    /**
     * Sets the Camel endpoint URI.
     *
     * @param uri the URI string to set
     */
    public void setUri(String uri) {
        this.uri = uri;
    }

    @Override
    public String toString() {
        return "ProducerSpec{" +
                "uri='" + uri + '\'' +
                '}';
    }
}
