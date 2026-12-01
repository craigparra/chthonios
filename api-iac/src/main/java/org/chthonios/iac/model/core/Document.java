package org.chthonios.iac.model.core;

/**
 * IAC resource representing a document stored in a {@link DocumentStore}. A {@code Document}
 * resource carries file metadata (content type, encoding, path, size) and an opaque data payload.
 *
 * @since 1.0.0
 */
public class Document extends Resource {

    /** Spec describing the document attributes and data. */
    public DocumentSpec spec;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public Document() {
    }

    /**
     * Constructs a {@code Document} with the given metadata and spec.
     *
     * @param metadata the resource metadata
     * @param spec     the document spec
     */
    public Document(ResourceMetadata metadata, DocumentSpec spec) {
        super("iac.chthonios.org/v1", "Document", metadata);
        this.spec = spec;
    }

    /**
     * Returns the document spec.
     *
     * @return the {@link DocumentSpec} instance
     */
    @Override
    public DocumentSpec getSpec() {
        return spec;
    }

    /**
     * Sets the document spec.
     *
     * @param spec the {@link DocumentSpec} to set
     */
    public void setSpec(DocumentSpec spec) {
        this.spec = spec;
    }
}
