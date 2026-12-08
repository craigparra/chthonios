package org.chthonios.jwt.service;

import org.chthonios.cache.sdk.Cache;
import org.chthonios.core.lang.InvalidCredentialException;
import io.jsonwebtoken.JwtBuilder;
import org.apache.commons.lang3.StringUtils;
import org.chthonios.jwt.conf.ReservedTokenIssuerConf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.chthonios.core.conf.Properties.*;

/**
 * Manages JWT token issuers, token issuance, claim verification, and key export.
 *
 * <p>An issuer is identified by a name and authenticated by a passphrase. Reserved issuers are
 * pre-loaded from {@link ReservedTokenIssuerConf}; all other
 * issuers are persisted on first use in an encrypted Hazelcast cache so the passphrase is
 * remembered for subsequent requests. Once an issuer is authenticated, token operations are
 * delegated to {@link TokenService} and key operations are delegated to {@link KeyService}.</p>
 *
 * @since 1.0.0
 */
@Component ()
public class TokenIssuerService {

    /** Signing algorithm used when the caller omits the algorithm or supplies an empty value. */
    public static final String DEFAULT_ALGORITHM = "HS256";

    /**
     * Resolved issuer credentials and signing algorithm. Its diagnostic string includes only the
     * issuer and algorithm.
     *
     * @param issuer issuer name
     * @param passphrase passphrase for that issuer
     * @param algorithm signing algorithm
     */
    private record SigningParameters(String issuer, String passphrase, String algorithm) {

        /**
         * Applies the default issuer, issuer-based passphrase and default signing algorithm to empty
         * inputs.
         *
         * @param issuer requested issuer
         * @param passphrase requested passphrase
         * @param algorithm requested signing algorithm
         */
        private SigningParameters {
            issuer = StringUtils.defaultIfEmpty(issuer, "default");
            passphrase = StringUtils.defaultIfEmpty(passphrase, issuer);
            algorithm = StringUtils.defaultIfEmpty(algorithm, DEFAULT_ALGORITHM);
        }

        /**
         * Formats the signing parameters for diagnostics, omitting the issuer passphrase.
         *
         * @return the issuer and algorithm
         */
        @Override
        public String toString() {
            return "SigningParameters[issuer=" + issuer + ", algorithm=" + algorithm + "]";
        }
    }

    @Autowired KeyService keyService;
    @Autowired TokenService tokenService;
    @Autowired
    Map<String, String> reservedTokenIssuers;
    @Autowired Cache cache;

    @Value(CACHE_NAMESPACE_RESERVED_JWT) private String cacheNamespace;
    @Value(CACHE_NAMESPACE_RESERVED_JWT_PASSPHRASE) private String cacheNamespaceSecret;
    @Value(JWT_CACHE_SALT) private String cacheNamespaceSalt;
    @Value(JWT_CACHE_ITERATIONS) private String cacheNamespaceIterations;
    @Value(JWT_ISSUER_DEFAULT_TTL) private int defaultTTLSeconds;

    /**
     * Verifies the issuer passphrase using the configured default TTL.
     *
     * @param issuer the issuer name to authenticate
     * @param secret the passphrase supplied by the caller
     * @throws Exception if the passphrase is invalid or the cache is unavailable
     */
    public void checkIssuer (String issuer, String secret) throws Exception {
        this.checkIssuer(issuer,secret,this.defaultTTLSeconds);
    }

    /**
     * Verifies the issuer passphrase, registering the issuer in cache if not yet known.
     *
     * <p>Reserved issuers are checked against the in-memory map first. Non-reserved issuers
     * are looked up in the encrypted cache; if no entry exists the passphrase is stored with
     * the given TTL so subsequent requests can validate it. If the stored passphrase does not
     * match an {@link InvalidCredentialException} is thrown.</p>
     *
     * @param issuer the issuer name to authenticate
     * @param secret the passphrase supplied by the caller
     * @param ttl    the cache entry TTL in seconds to apply when registering a new issuer
     * @throws Exception if the passphrase is invalid or the cache is unavailable
     */
    public void  checkIssuer (String issuer, String secret, long ttl) throws Exception {
        if (StringUtils.isNotEmpty(reservedTokenIssuers.get(issuer))) {
            if (reservedTokenIssuers.get(issuer).equals(secret) ) {
                // good to go
            } else {
                throw new InvalidCredentialException("Issuer passphrase is invalid.");
            }
        } else {
            // check cache

            String result = (String)cache.get(
                    cacheNamespace,
                    cacheNamespaceSecret,
                    cacheNamespaceSalt,
                    cacheNamespaceIterations,
                    issuer
            ).getBody();

            // If there is a secret stored, compare it
            if (StringUtils.isNotEmpty(result)) {
                if (!secret.equals(result)){
                    throw new InvalidCredentialException("Issuer passphrase is invalid.");
                }
            }
            //if there is not secret stored, cache it
            else {
                cache.put(
                        cacheNamespace,
                        cacheNamespaceSecret,
                        cacheNamespaceSalt,
                        cacheNamespaceIterations,
                        issuer,
                        secret,
                        String.valueOf(ttl)
                );
            }
        }
    }

    /**
     * Resolves the signing defaults and checks the passphrase for the resulting issuer.
     *
     * @param issuer issuer name
     * @param secret issuer passphrase
     * @param algorithm signing algorithm
     * @return the authenticated signing parameters
     * @throws Exception if the issuer credential check fails
     */
    private SigningParameters authenticateIssuer(String issuer, String secret, String algorithm) throws Exception {
        var signing = new SigningParameters(issuer, secret, algorithm);
        checkIssuer(signing.issuer(), signing.passphrase());
        return signing;
    }

    /**
     * Issues a signed JWT for the given issuer using standard JWT claims.
     *
     * <p>Authenticates the issuer via {@link #checkIssuer(String, String)}, then builds the
     * token using {@link TokenService#buildToken} with the provided claims, and signs it.</p>
     *
     * @param issuer     the issuer name
     * @param secret     the issuer passphrase
     * @param algorithm  the signing algorithm identifier
     * @param subject    the {@code sub} claim value
     * @param audience   the {@code aud} claim as a list of strings
     * @param id         the {@code jti} claim value
     * @param issuedAt   the {@code iat} claim as epoch milliseconds
     * @param expiration the {@code exp} claim as epoch milliseconds
     * @param notBefore  the {@code nbf} claim as epoch milliseconds
     * @param claims     additional custom claims as a map
     * @return a map containing the signed JWT string under key {@code token} and the
     *         {@link JwtBuilder} under key {@code jwtBuilder}
     * @throws Exception if issuer authentication fails or token signing fails
     */
    public Map<String,Object> issueToken (String issuer, String secret, String algorithm, String subject, List<String> audience, String id, Long issuedAt, Long expiration, Long notBefore, Map<String,Object> claims) throws Exception {
        var signing = authenticateIssuer(issuer, secret, algorithm);
        JwtBuilder jwtBuilder = this.tokenService.buildToken(signing.issuer(),subject,audience,id,issuedAt,expiration,notBefore,claims);
        String token = this.tokenService.getSignedToken(jwtBuilder, signing.passphrase(), signing.algorithm());
        Map <String,Object> result = new LinkedHashMap<>();
        result.put("token",token);
        result.put("jwtBuilder",jwtBuilder);
        return result;
    }

    /**
     * Issues a signed JWT for the given issuer using raw opaque content as the token payload.
     *
     * <p>Authenticates the issuer via {@link #checkIssuer(String, String)}, then builds the
     * token using {@link TokenService#buildToken(String, String)} and signs it.</p>
     *
     * @param issuer      the issuer name
     * @param secret      the issuer passphrase
     * @param algorithm   the signing algorithm identifier
     * @param content     the raw payload content
     * @param contentType the MIME type of the payload content
     * @return a map containing the signed JWT string under key {@code token} and the
     *         {@link JwtBuilder} under key {@code jwtBuilder}
     * @throws Exception if issuer authentication fails or token signing fails
     */
    public Map<String,Object> issueToken (String issuer, String secret, String algorithm, String content, String contentType) throws Exception {
        var signing = authenticateIssuer(issuer, secret, algorithm);
        JwtBuilder jwtBuilder = this.tokenService.buildToken(StringUtils.defaultString(content),contentType);
        String token = this.tokenService.getSignedToken(jwtBuilder, signing.passphrase(), signing.algorithm());
        Map <String,Object> result = new LinkedHashMap<>();
        result.put("token",token);
        result.put("jwtBuilder",jwtBuilder);
        return result;
    }

    /**
     * Verifies a signed JWT and returns its raw content payload.
     *
     * <p>Authenticates the issuer before verifying the token signature and extracting content.</p>
     *
     * @param issuer    the issuer name
     * @param secret    the issuer passphrase
     * @param algorithm the signing algorithm used when the token was issued
     * @param token     the compact JWT string to verify
     * @return a map containing the verified JWT header, payload bytes, and digest
     * @throws Exception if issuer authentication fails or token verification fails
     */
    public Object getIssuedContent(String issuer, String secret, String algorithm, String token) throws Exception {
        var signing = authenticateIssuer(issuer, secret, algorithm);
        return this.tokenService.verifySignedTokenContent(token,signing.passphrase(),signing.algorithm());
    }

    /**
     * Verifies a signed JWT and returns its standard claims payload.
     *
     * <p>Authenticates the issuer before verifying the token signature and extracting claims.</p>
     *
     * @param issuer    the issuer name
     * @param secret    the issuer passphrase
     * @param algorithm the signing algorithm used when the token was issued
     * @param token     the compact JWT string to verify
     * @return a map containing the verified JWT header, claims payload, and digest
     * @throws Exception if issuer authentication fails or token verification fails
     */
    public Object getIssuedClaims(String issuer, String secret, String algorithm, String token) throws Exception {
        var signing = authenticateIssuer(issuer, secret, algorithm);
        return this.tokenService.verifySignedTokenClaims(token,signing.passphrase(),signing.algorithm());
    }

    /**
     * Returns the PEM-encoded signing keys for the specified issuer and algorithm.
     *
     * <p>Authenticates the issuer before exporting the key material.</p>
     *
     * @param issuer    the issuer name
     * @param secret    the issuer passphrase
     * @param algorithm the algorithm identifying which key pair to export
     * @return the PEM-encoded key string
     * @throws Exception if issuer authentication fails or key export fails
     */
    public String getIssuerKeys(String issuer, String secret, String algorithm) throws Exception {
        var signing = authenticateIssuer(issuer, secret, algorithm);
        return this.keyService.getVerifyingKeyAsPem(signing.passphrase(),signing.algorithm());
    }
}
