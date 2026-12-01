package org.chthonios.iac.model.core;

/**
 * IAC resource representing a cryptographic configuration (a Cryptograph). A {@code Cryptograph}
 * resource defines the key, algorithm, passphrase, salt, and iteration parameters used for
 * encryption or hashing operations within the IAC platform.
 *
 * @since 1.0.0
 */
public class Cryptograph extends Resource {

    /** Spec containing the cryptographic parameters. */
    public CryptographSpec spec;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public Cryptograph() {
    }

    /**
     * Constructs a {@code Cryptograph} resource with the given metadata and spec.
     *
     * @param metadata the resource metadata
     * @param spec     the cryptographic spec
     */
    public Cryptograph(ResourceMetadata metadata, CryptographSpec spec) {
        super("iac.chthonios.org/v1", "Cryptograph", metadata);
        this.spec = spec;
    }

    /**
     * Returns the cryptographic spec.
     *
     * @return the {@link CryptographSpec} instance
     */
    @Override
    public CryptographSpec getSpec() {
        return spec;
    }

    /**
     * Sets the cryptographic spec.
     *
     * @param spec the {@link CryptographSpec} to set
     */
    public void setSpec(CryptographSpec spec) {
        this.spec = spec;
    }
}
