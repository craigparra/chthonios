package org.chthonios.iac.model.core;

/**
 * Spec for a {@link Cryptograph} resource, holding the cryptographic parameters: key name,
 * encryption algorithm, digest algorithm, passphrase, salt, and iteration count.
 *
 * @since 1.0.0
 */
public class CryptographSpec {

    /** The logical key name used to identify this cryptographic configuration. */
    public String key;
    /** The encryption algorithm identifier (e.g. {@code AES/CBC/PKCS5Padding}). */
    public String encryptionAlgorithm;
    /** The digest/hash algorithm identifier (e.g. {@code SHA-256}). */
    public String digestAlgorithm;
    /** The passphrase used for key derivation. */
    public String passphrase;
    /** The salt used for key derivation; defaults to the passphrase when not specified. */
    public String salt;
    /** The number of key-derivation iterations; defaults to {@code 1}. */
    public int iterations = 1;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public CryptographSpec() {
    }

    /**
     * Constructs a spec with a key and passphrase; salt defaults to the passphrase value.
     *
     * @param key        the logical key name
     * @param passphrase the passphrase (also used as salt)
     */
    public CryptographSpec(String key, String passphrase) {
        this.key = key;
        this.passphrase = passphrase;
        this.salt = passphrase;
    }

    /**
     * Constructs a spec with a key, passphrase, and explicit salt.
     *
     * @param key        the logical key name
     * @param passphrase the passphrase
     * @param salt       the salt for key derivation
     */
    public CryptographSpec(String key, String passphrase, String salt) {
        this.key = key;
        this.passphrase = passphrase;
        this.salt = salt;
    }

    /**
     * Constructs a spec with a key, passphrase, salt, and iteration count.
     *
     * @param key        the logical key name
     * @param passphrase the passphrase
     * @param salt       the salt for key derivation
     * @param iterations the number of key-derivation iterations
     */
    public CryptographSpec(String key, String passphrase, String salt, int iterations) {
        this.key = key;
        this.passphrase = passphrase;
        this.salt = salt;
        this.iterations = iterations;
    }

    /**
     * Constructs a spec with a key, digest algorithm, passphrase, salt, and iteration count.
     *
     * @param key             the logical key name
     * @param digestAlgorithm the digest algorithm identifier
     * @param passphrase      the passphrase
     * @param salt            the salt for key derivation
     * @param iterations      the number of key-derivation iterations
     */
    public CryptographSpec(String key, String digestAlgorithm, String passphrase, String salt, int iterations) {
        this.key = key;
        this.digestAlgorithm = digestAlgorithm;
        this.passphrase = passphrase;
        this.salt = salt;
        this.iterations = iterations;
    }

    /**
     * Constructs a fully-specified cryptographic spec.
     *
     * @param key                 the logical key name
     * @param encryptionAlgorithm the encryption algorithm identifier
     * @param digestAlgorithm     the digest algorithm identifier
     * @param passphrase          the passphrase
     * @param salt                the salt for key derivation
     * @param iterations          the number of key-derivation iterations
     */
    public CryptographSpec(String key, String encryptionAlgorithm, String digestAlgorithm, String passphrase, String salt, int iterations) {
        this.key = key;
        this.encryptionAlgorithm = encryptionAlgorithm;
        this.digestAlgorithm = digestAlgorithm;
        this.passphrase = passphrase;
        this.salt = salt;
        this.iterations = iterations;
    }

    /**
     * Returns the logical key name.
     *
     * @return the key name
     */
    public String getKey() {
        return key;
    }

    /**
     * Sets the logical key name.
     *
     * @param key the key name to set
     */
    public void setKey(String key) {
        this.key = key;
    }

    /**
     * Returns the encryption algorithm identifier.
     *
     * @return the encryption algorithm string
     */
    public String getEncryptionAlgorithm() {
        return encryptionAlgorithm;
    }

    /**
     * Sets the encryption algorithm identifier.
     *
     * @param encryptionAlgorithm the encryption algorithm string to set
     */
    public void setEncryptionAlgorithm(String encryptionAlgorithm) {
        this.encryptionAlgorithm = encryptionAlgorithm;
    }

    /**
     * Returns the digest algorithm identifier.
     *
     * @return the digest algorithm string
     */
    public String getDigestAlgorithm() {
        return digestAlgorithm;
    }

    /**
     * Sets the digest algorithm identifier.
     *
     * @param digestAlgorithm the digest algorithm string to set
     */
    public void setDigestAlgorithm(String digestAlgorithm) {
        this.digestAlgorithm = digestAlgorithm;
    }

    /**
     * Returns the passphrase.
     *
     * @return the passphrase string
     */
    public String getPassphrase() {
        return passphrase;
    }

    /**
     * Sets the passphrase. If the salt has not been set, also initialises the salt to this value.
     *
     * @param passphrase the passphrase to set
     */
    public void setPassphrase(String passphrase) {
        this.passphrase = passphrase;
        if (salt == null) {
            this.salt = passphrase;
        }
    }

    /**
     * Returns the salt.
     *
     * @return the salt string
     */
    public String getSalt() {
        return salt;
    }

    /**
     * Sets the salt.
     *
     * @param salt the salt string to set
     */
    public void setSalt(String salt) {
        this.salt = salt;
    }

    /**
     * Returns the number of key-derivation iterations.
     *
     * @return the iteration count
     */
    public int getIterations() {
        return iterations;
    }

    /**
     * Sets the number of key-derivation iterations.
     *
     * @param iterations the iteration count to set
     */
    public void setIterations(int iterations) {
        this.iterations = iterations;
    }

    @Override
    public String toString() {
        return "CryptographSpec{" +
                "key='" + key + '\'' +
                ", encryptionAlgorithm='" + encryptionAlgorithm + '\'' +
                ", digestAlgorithm='" + digestAlgorithm + '\'' +
                ", passphrase='" + passphrase + '\'' +
                ", salt='" + salt + '\'' +
                ", iterations=" + iterations +
                '}';
    }
}
