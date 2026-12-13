package org.chthonios.jwt.model;

/**
 * Asks for a token to be verified.
 *
 * @param issuer the issuer whose key signed the token
 * @param passphrase the issuer's passphrase; defaults to the issuer's name
 * @param algorithm JWT algorithm the token must use; defaults to {@code HS256}
 * @param token the compact JWT
 * @since 1.0.0
 */
public record VerifyRequest(
    String issuer,
    String passphrase,
    String algorithm,
    String token
) {
    /** Leaves out the passphrase and token, because Spring can log request bodies. */
    @Override
    public String toString() {
        return "VerifyRequest[issuer=" + issuer + ", algorithm=" + algorithm + "]";
    }
}
