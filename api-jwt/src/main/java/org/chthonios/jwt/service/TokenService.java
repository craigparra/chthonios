package org.chthonios.jwt.service;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.Jwt;
import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.MalformedJwtException;
import io.jsonwebtoken.UnsupportedJwtException;
import io.jsonwebtoken.io.DecodingException;
import io.jsonwebtoken.security.SecureDigestAlgorithm;
import org.apache.commons.lang3.StringUtils;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.core.lang.InvalidCredentialException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import javax.crypto.SecretKey;
import java.security.Key;
import java.security.PublicKey;
import java.util.*;

/**
 * Service responsible for building, signing, and verifying JSON Web Tokens.
 *
 * <p>Provides factory methods that accept either standard JWT claims or raw opaque content,
 * produce a {@link JwtBuilder}, and sign it with a key obtained from {@link KeyService}.
 * Verification checks that a token uses the algorithm the caller names, then returns its
 * header, claims and digest in a linked map. A configurable clock-skew
 * tolerance (default 30 seconds) is applied during verification to accommodate minor time
 * differences between issuer and verifier.</p>
 *
 * @since 1.0.0
 */
@Component ()
public class TokenService {

    private static final ObjectMapper JSON = JsonMapper.builder().build();
    private static final String MALFORMED_TOKEN = "The token is not a valid JWT.";

    @Autowired KeyService keyService;
    @Value("${chthonios.service.jwt.default.clock.skew.seconds:30}") private int clockSkewSeconds;

    /**
     * Signs a token with the named algorithm, or leaves it unsigned if that is {@code none}.
     *
     * @param jwtBuilder the builder containing the token claims or content
     * @param secret     the issuer passphrase used to derive the signing key
     * @param algorithm  the JWT algorithm name
     * @return the compact JWT string
     * @throws Exception if the algorithm is not supported, or key generation or signing fails
     */
    public String encode(JwtBuilder jwtBuilder, String secret, String algorithm) throws Exception {
        if (KeyService.NONE.equals(algorithm)) {
            return jwtBuilder.compact();
        }
        @SuppressWarnings("unchecked")
        var signature = (SecureDigestAlgorithm<Key, ?>) this.keyService.getAlgorithm(algorithm);
        // Name the algorithm: signWith(key) alone would guess it from the key.
        return jwtBuilder.signWith(this.keyService.getSigningKey(secret, algorithm), signature).compact();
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
     * Verifies a token with the named algorithm and returns its claims.
     *
     * <p>With {@code none} there is no signature to check, so the claims prove nothing about who
     * issued the token. Expiry and not-before are still checked, and the digest is empty.</p>
     *
     * @param token     the compact JWT string to verify
     * @param secret    the issuer passphrase used to derive the verifying key
     * @param algorithm the JWT algorithm name the token must use
     * @return a map containing the JWT {@code header}, claims {@code payload}, and {@code digest}
     * @throws BadRequestException if the algorithm is not supported, or the token is malformed or has no claims
     * @throws InvalidCredentialException if the token uses a different algorithm
     * @throws Exception if the signature, expiry or not-before check fails
     */
    public Map<String,Object> verifyClaims(String token, String secret, String algorithm) throws Exception {
        boolean unsigned = KeyService.NONE.equals(algorithm);
        if (!unsigned) this.keyService.getAlgorithm(algorithm);
        requireAlgorithm(token, algorithm);
        var key = unsigned ? null : this.keyService.getVerifyingKey(secret, algorithm);
        var parser = Jwts.parser().clockSkewSeconds(this.clockSkewSeconds);
        if (unsigned) parser.unsecured();
        else if (key instanceof PublicKey publicKey) parser.verifyWith(publicKey);
        else parser.verifyWith((SecretKey) key);
        try {
            Jwt<?, Claims> jwt = unsigned
                    ? parser.build().parseUnsecuredClaims(token) : parser.build().parseSignedClaims(token);
            Map<String,Object> result = new LinkedHashMap<>();
            result.put("header", jwt.getHeader());
            result.put("payload", jwt.getPayload());
            result.put("digest", jwt instanceof Jws<?> jws ? Base64.getUrlEncoder().encodeToString(jws.getDigest()) : "");
            return result;
        } catch (MalformedJwtException | DecodingException e) {
            throw new BadRequestException(MALFORMED_TOKEN);
        } catch (UnsupportedJwtException e) {
            throw new BadRequestException("The token has no claims.");
        }
    }

    // The parser accepts any algorithm that fits the key, so check the one the token names first.
    private void requireAlgorithm(String token, String algorithm) throws Exception {
        Object actual;
        try {
            var header = Base64.getUrlDecoder().decode(StringUtils.substringBefore(StringUtils.defaultString(token), "."));
            var fields = JSON.readValue(header, new TypeReference<Map<String,Object>>(){});
            if (fields == null) throw new BadRequestException(MALFORMED_TOKEN);
            actual = fields.get("alg");
        } catch (IllegalArgumentException | JacksonException e) {
            throw new BadRequestException(MALFORMED_TOKEN);
        }
        if (!algorithm.equals(actual)) {
            throw new InvalidCredentialException("The token uses " + actual + ", not " + algorithm + ".");
        }
    }
}
