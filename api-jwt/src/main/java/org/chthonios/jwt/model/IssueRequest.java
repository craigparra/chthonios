package org.chthonios.jwt.model;

import java.util.List;
import java.util.Map;

/**
 * Asks for a token to be issued. Every field is optional.
 *
 * @param issuer the {@code iss} claim, and the issuer whose key signs the token
 * @param passphrase the issuer's passphrase; defaults to the issuer's name
 * @param algorithm JWT algorithm name; defaults to {@code HS256}
 * @param content payload to sign in place of claims, used when {@code contentType} is set
 * @param contentType MIME type of {@code content}
 * @param subject the {@code sub} claim
 * @param audience the {@code aud} claim
 * @param id the {@code jti} claim
 * @param issuedAt the {@code iat} claim as epoch milliseconds
 * @param expiration the {@code exp} claim as epoch milliseconds
 * @param notBefore the {@code nbf} claim as epoch milliseconds
 * @param claims additional claims
 * @since 1.0.0
 */
public record IssueRequest(
    String issuer,
    String passphrase,
    String algorithm,
    String content,
    String contentType,
    String subject,
    List<String> audience,
    String id,
    Long issuedAt,
    Long expiration,
    Long notBefore,
    Map<String, Object> claims
) {
    /** Leaves out the passphrase and payload, because Spring can log request bodies. */
    @Override
    public String toString() {
        return "IssueRequest[issuer=" + issuer + ", algorithm=" + algorithm + "]";
    }
}
