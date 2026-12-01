package org.chthonios.jwt.service;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.Jwts;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.security.Key;
import java.security.PublicKey;
import java.util.*;

/**
 * Service responsible for building, signing, and verifying JSON Web Tokens.
 *
 * <p>Provides factory methods that accept either standard JWT claims or raw opaque content,
 * produce a {@link JwtBuilder}, and sign it with a key obtained from {@link KeyService}.
 * Verification methods parse and verify both claims-based and content-based signed tokens,
 * returning the JWT header, payload, and digest in a linked map. A configurable clock-skew
 * tolerance (default 30 seconds) is applied during verification to accommodate minor time
 * differences between issuer and verifier.</p>
 *
 * @since 1.0.0
 */
@Component ()
public class TokenService {

    @Autowired KeyService keyService;
    @Value("${chthonios.service.jwt.default.clock.skew.seconds:30}") private int clockSkewSeconds;

    /**
     * Signs a {@link JwtBuilder} using the default {@code RS256} algorithm.
     *
     * @param jwtBuilder the builder containing the token claims or content
     * @param secret     the issuer passphrase used to derive the signing key
     * @return the signed compact JWT string
     * @throws Exception if key generation or signing fails
     */
    public String getSignedToken (JwtBuilder jwtBuilder, String secret) throws Exception {
        return getSignedToken(jwtBuilder,secret,"RS256");
    }

    /**
     * Signs a {@link JwtBuilder} using the specified algorithm.
     *
     * @param jwtBuilder the builder containing the token claims or content
     * @param secret     the issuer passphrase used to derive the signing key
     * @param algorithm  the JWT signing algorithm identifier
     * @return the signed compact JWT string
     * @throws Exception if key generation or signing fails
     */
    public String getSignedToken (JwtBuilder jwtBuilder, String secret, String algorithm) throws Exception {
        return getSignedToken(jwtBuilder,this.keyService.getSigningKey(secret,algorithm));
    }

    /**
     * Signs a {@link JwtBuilder} with an already-resolved {@link Key}.
     *
     * @param jwtBuilder the builder containing the token claims or content
     * @param key        the signing key
     * @return the signed compact JWT string
     */
    public String getSignedToken (JwtBuilder jwtBuilder, Key key) {
        jwtBuilder.signWith(key);
        return jwtBuilder.compact();
    }

    /**
     * Builds a {@link JwtBuilder} populated with the provided standard JWT claims.
     *
     * <p>Only non-null / non-empty values are applied; optional claims ({@code sub}, {@code aud},
     * {@code iat}, {@code jti}, {@code exp}, {@code nbf}, custom claims) are silently omitted
     * when {@code null}.</p>
     *
     * @param issuer     the {@code iss} claim value
     * @param subject    the {@code sub} claim value, or {@code null} to omit
     * @param audience   the {@code aud} claim as a list of strings, or {@code null} to omit
     * @param id         the {@code jti} claim value, or {@code null} to omit
     * @param issuedAt   the {@code iat} claim as epoch milliseconds, or {@code null} to omit
     * @param expiration the {@code exp} claim as epoch milliseconds, or {@code null} to omit
     * @param notBefore  the {@code nbf} claim as epoch milliseconds, or {@code null} to omit
     * @param claims     additional custom claims as a map, or {@code null} to omit
     * @return a configured {@link JwtBuilder} ready to be signed
     */
    JwtBuilder buildToken(String issuer, String subject, List<String> audience, String id, Long issuedAt, Long expiration, Long notBefore, Map<String,Object> claims){
        JwtBuilder jwtBuilder = Jwts.builder();
        jwtBuilder = jwtBuilder.issuer(issuer)  ;                                        // iss
        if (StringUtils.isNotEmpty(subject)) jwtBuilder = jwtBuilder.subject(subject);                          // sub
        if (audience != null) {
            for (String member : audience) jwtBuilder = jwtBuilder.audience().add(member).and();
        }

        if (issuedAt != null) jwtBuilder = jwtBuilder.issuedAt( new Date(issuedAt));            // iat
        if (StringUtils.isNotEmpty(id)) jwtBuilder = jwtBuilder.id(id);                         // jti
        if (expiration != null) jwtBuilder = jwtBuilder.expiration(new Date(expiration));       // exp
        if (notBefore != null) jwtBuilder = jwtBuilder.notBefore(new Date(notBefore));          // nbf
        if (claims != null) {
            for ( Map.Entry<String,Object> entry : claims.entrySet()) jwtBuilder = jwtBuilder.claim(entry.getKey(), entry.getValue());
        }

        return jwtBuilder;
    }

    /**
     * Builds a {@link JwtBuilder} with a raw opaque content payload.
     *
     * @param content     the raw payload content
     * @param contentType the MIME type of the payload content
     * @return a configured {@link JwtBuilder} ready to be signed
     */
    public JwtBuilder buildToken(String content, String contentType){
        JwtBuilder jwtBuilder = Jwts.builder();
        jwtBuilder = jwtBuilder.content(content,contentType);
        return jwtBuilder;
    }

    /**
     * Verifies a signed JWT and returns its standard claims using the default {@code RS256} algorithm.
     *
     * @param token  the compact JWT string to verify
     * @param secret the issuer passphrase used to derive the verifying key
     * @return a map containing the JWT header, claims payload, and digest
     * @throws Exception if the signature is invalid, the token has expired, or parsing fails
     */
    public Map<String,Object> verifySignedTokenClaims (String token, String secret) throws Exception {
     return this.verifySignedTokenClaims(token,secret, "RS256");
    }

    /**
     * Verifies a signed JWT and returns its standard claims using the specified algorithm.
     *
     * @param token     the compact JWT string to verify
     * @param secret    the issuer passphrase used to derive the verifying key
     * @param algorithm the JWT signing algorithm identifier
     * @return a map containing the JWT header, claims payload, and digest
     * @throws Exception if the signature is invalid, the token has expired, or parsing fails
     */
    public Map<String,Object> verifySignedTokenClaims (String token, String secret, String algorithm ) throws Exception {
        return verifySignedTokenClaims(token,this.keyService.getVerifyingKey(secret,algorithm));
    }

    /**
     * Verifies a signed JWT and returns its standard claims using an already-resolved {@link Key}.
     *
     * <p>Applies the configured clock-skew tolerance. Returns a map with keys
     * {@code header}, {@code payload}, and {@code digest}.</p>
     *
     * @param token the compact JWT string to verify
     * @param key   the verifying key ({@link PublicKey} for RSA/EC, {@link SecretKey} for HMAC)
     * @return a map containing the JWT header, claims payload, and digest
     * @throws Exception if the signature is invalid, the token has expired, or parsing fails
     */
    public Map<String,Object> verifySignedTokenClaims (String token, Key key) throws Exception {
        Jws<Claims> jws;
        if (key instanceof PublicKey)
            jws = Jwts.parser().clockSkewSeconds(this.clockSkewSeconds).verifyWith((PublicKey) key).build().parseSignedClaims(token);
        else
            jws = Jwts.parser().clockSkewSeconds(this.clockSkewSeconds).verifyWith((SecretKey) key).build().parseSignedClaims(token);
        Map <String,Object> result = new LinkedHashMap<>();
        result.put("header", jws.getHeader());
        result.put("payload", jws.getPayload());
        result.put("digest", Base64.getUrlEncoder().encodeToString(jws.getDigest()));
        return  result;
    }

    /**
     * Verifies a signed JWT with opaque content and returns its content payload
     * using the default {@code RS256} algorithm.
     *
     * @param token  the compact JWT string to verify
     * @param secret the issuer passphrase used to derive the verifying key
     * @return a map containing the JWT header, payload bytes, and digest
     * @throws Exception if the signature is invalid, the token has expired, or parsing fails
     */
    public Map<String,Object> verifySignedTokenContent (String token, String secret) throws Exception {
        return verifySignedTokenContent (token, secret, "RS256");
    }

    /**
     * Verifies a signed JWT with opaque content and returns its content payload
     * using the specified algorithm.
     *
     * @param token     the compact JWT string to verify
     * @param secret    the issuer passphrase used to derive the verifying key
     * @param algorithm the JWT signing algorithm identifier
     * @return a map containing the JWT header, payload bytes, and digest
     * @throws Exception if the signature is invalid, the token has expired, or parsing fails
     */
    public Map<String,Object> verifySignedTokenContent (String token, String secret, String algorithm) throws Exception {
        return verifySignedTokenContent(token,this.keyService.getVerifyingKey(secret,algorithm));
    }

    /**
     * Verifies a signed JWT with opaque content and returns its content payload
     * using an already-resolved {@link Key}.
     *
     * <p>Applies the configured clock-skew tolerance. Returns a map with keys
     * {@code header}, {@code payload} (raw bytes), and {@code digest}.</p>
     *
     * @param token the compact JWT string to verify
     * @param key   the verifying key ({@link PublicKey} for RSA/EC, {@link SecretKey} for HMAC)
     * @return a map containing the JWT header, raw payload bytes, and digest
     * @throws Exception if the signature is invalid, the token has expired, or parsing fails
     */
    public Map<String,Object> verifySignedTokenContent (String token, Key key) throws Exception {
        Jws<byte[]> jws;
        if (key instanceof PublicKey)
            jws = Jwts.parser().clockSkewSeconds(this.clockSkewSeconds).verifyWith((PublicKey)key).build().parseSignedContent(token);
        else
            jws = Jwts.parser().clockSkewSeconds(this.clockSkewSeconds).verifyWith((SecretKey)key).build().parseSignedContent(token);
        Map <String,Object> result = new LinkedHashMap<>();
        result.put("header", jws.getHeader());
        result.put("payload", jws.getPayload());
        result.put("digest", Base64.getUrlEncoder().encodeToString(jws.getDigest()));
        return result;
    }
}
