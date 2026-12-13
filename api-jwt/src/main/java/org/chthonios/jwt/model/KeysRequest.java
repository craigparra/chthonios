package org.chthonios.jwt.model;

/**
 * Asks for an issuer's keys.
 *
 * @param issuer the issuer's name
 * @param passphrase the issuer's passphrase; required when {@code includePrivate} is set
 * @param algorithm JWT algorithm whose keys to export
 * @param includePrivate whether to include the private key or shared secret
 * @since 1.0.0
 */
public record KeysRequest(
    String issuer,
    String passphrase,
    String algorithm,
    boolean includePrivate
) {
    /** Leaves out the passphrase, because Spring can log request bodies. */
    @Override
    public String toString() {
        return "KeysRequest[issuer=" + issuer + ", algorithm=" + algorithm + ", includePrivate=" + includePrivate + "]";
    }
}
