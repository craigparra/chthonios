package org.chthonios.jwt.sdk;

import tools.jackson.core.type.TypeReference;
import org.chthonios.core.sdk.AbstractClient;
import org.chthonios.core.model.RemoteExchange;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.JWT_QUEUE_URI_SDK;

/**
 * SDK client for the Chthonios JSON Web Token (JWT) service.
 *
 * <p>Provides programmatic access to three JWT bus operations: issuing a token,
 * verifying a token and returning its claims, and exporting an issuer's keys.
 * Each method constructs a {@link RemoteExchange}, populates the appropriate JWT headers,
 * and dispatches over JMS via the inherited {@code request} method. Responses are returned
 * as typed {@link RemoteExchange} wrappers so callers can inspect both the body and
 * response headers.</p>
 *
 * @since 1.0.0
 */
@Component
public class Jwt extends AbstractClient {

    @Value(JWT_QUEUE_URI_SDK) private String uri;

    /**
     * {@inheritDoc}
     */
    protected String getRemoteUri() {
        return this.uri;
    }

    /**
     * Issues a signed JSON Web Token for the specified issuer with the given claims.
     *
     * <p>All parameters are optional; pass {@code null} for any claim that should be omitted
     * from the token. When {@code contentType} is non-null the token body is treated as opaque
     * content rather than a standard claims set.</p>
     *
     * @param issuer      the {@code iss} claim value
     * @param passphrase  the issuer passphrase used to authenticate and reserve the issuer
     * @param algorithm   the signing algorithm (e.g. {@code RS256}, {@code HS256}), or {@code none} for an unsigned token
     * @param content     optional raw payload content used when {@code contentType} is set
     * @param contentType MIME type of the raw payload; when set, standard claims are not used
     * @param subject     the {@code sub} claim value
     * @param audience    the {@code aud} claim as a JSON array string
     * @param id          the {@code jti} claim value
     * @param issuedAt    the {@code iat} claim as epoch milliseconds
     * @param expiration  the {@code exp} claim as epoch milliseconds
     * @param notBefore   the {@code nbf} claim as epoch milliseconds
     * @param claims      additional custom claims as a JSON object string
     * @return a {@link RemoteExchange} whose body contains the signed compact JWT string
     * @throws Exception if the issuer passphrase is invalid or signing fails
     */
    public RemoteExchange<String> issue(String issuer, String passphrase, String algorithm, String content, String contentType, String subject, String audience, String id, String issuedAt, String expiration, String notBefore, String claims) throws Exception {
        RemoteExchange<String> remoteExchange = new RemoteExchange<String>();
        remoteExchange.setHeader(JWT_ALGORITHM, algorithm);
        remoteExchange.setHeader(JWT_AUDIENCE, audience);
        remoteExchange.setHeader(JWT_CLAIMS, claims);
        remoteExchange.setHeader(JWT_CONTENT, content);
        remoteExchange.setHeader(JWT_CONTENT_TYPE, contentType);
        remoteExchange.setHeader(JWT_EXPIRATION, expiration);
        remoteExchange.setHeader(JWT_ID, id);
        remoteExchange.setHeader(JWT_ISSUED_AT, issuedAt);
        remoteExchange.setHeader(JWT_ISSUER, issuer);
        remoteExchange.setHeader(JWT_ISSUER_PASSPHRASE, passphrase);
        remoteExchange.setHeader(JWT_OPERATION, JWT_OPERATION_ISSUE);
        remoteExchange.setHeader(JWT_NOT_BEFORE, notBefore);
        remoteExchange.setHeader(JWT_SUBJECT, subject);
        return request(remoteExchange, new RemoteExchange<String>(), new TypeReference<String>() {});
    }

    /**
     * Verifies and parses the claims of a signed JSON Web Token.
     *
     * @param issuer     the {@code iss} claim value identifying the issuer whose key is used to verify
     * @param passphrase the issuer passphrase
     * @param algorithm  the signing algorithm used when the token was issued
     * @param token      the compact JWT string to verify and parse
     * @return a {@link RemoteExchange} whose body is a map containing the JWT header, payload claims, and digest
     * @throws Exception if the token signature is invalid, the token has expired, or parsing fails
     */
    public RemoteExchange<Object> verify(String issuer, String passphrase, String algorithm, String token) throws Exception {
        RemoteExchange<Object> remoteExchange = new RemoteExchange<Object>();
        remoteExchange.setHeader(JWT_OPERATION, JWT_OPERATION_VERIFY);
        remoteExchange.setHeader(JWT_ISSUER, issuer);
        remoteExchange.setHeader(JWT_ISSUER_PASSPHRASE, passphrase);
        remoteExchange.setHeader(JWT_ALGORITHM, algorithm);
        remoteExchange.setHeader(JWT_TOKEN, token);
        return request(remoteExchange, new RemoteExchange<Object>(), new TypeReference<Object>(){});
    }

    /**
     * Exports an issuer's keys as PEM: the public key, and the private key only when asked for.
     *
     * @param issuer     the issuer name
     * @param passphrase the issuer passphrase; required to export the private key
     * @param algorithm  the algorithm identifying which key pair to export
     * @param includePrivate whether to include the private key or shared secret
     * @return a {@link RemoteExchange} whose body contains the PEM-encoded key string
     * @throws Exception if the issuer passphrase is invalid or key export fails
     */
    public RemoteExchange<String> keys(String issuer, String passphrase, String algorithm, boolean includePrivate) throws Exception {
        RemoteExchange<String> remoteExchange = new RemoteExchange<String>();
        remoteExchange.setHeader(JWT_OPERATION, JWT_OPERATION_KEYS);
        remoteExchange.setHeader(JWT_ISSUER, issuer);
        remoteExchange.setHeader(JWT_ISSUER_PASSPHRASE, passphrase);
        remoteExchange.setHeader(JWT_ALGORITHM, algorithm);
        remoteExchange.setHeader(JWT_INCLUDE_PRIVATE, String.valueOf(includePrivate));
        return request(remoteExchange, new RemoteExchange<String>(), new TypeReference<String>(){});
    }

}
