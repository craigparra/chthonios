package org.chthonios.jwt.service;

import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.Jwts;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.core.lang.InvalidCredentialException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.crypto.SecretKey;
import java.security.Key;
import java.util.Date;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Checks that tokens are signed and verified with the algorithm the caller names.
 *
 * @since 1.0.0
 */
class TokenServiceTest {

    private final TokenService tokens = new TokenService();

    @BeforeEach
    void setKeys() {
        tokens.keyService = new KeyService();
    }

    @ParameterizedTest
    @ValueSource(strings = {"HS256", "HS384", "HS512", "RS256", "RS384", "RS512",
            "PS256", "PS384", "PS512", "ES256", "ES384", "ES512"})
    void signsAndVerifiesWithTheNamedAlgorithm(String algorithm) throws Exception {
        var token = tokens.encode(Jwts.builder().subject("reader"), "secret", algorithm);
        var verified = tokens.verifyClaims(token, "secret", algorithm);
        assertEquals(algorithm, ((Map<?, ?>) verified.get("header")).get("alg"));
        assertEquals("reader", ((Map<?, ?>) verified.get("payload")).get("sub"));
    }

    @Test
    void refusesAWeakerAlgorithmOnTheSameKey() throws Exception {
        var key = (SecretKey) new KeyService().getSigningKey("secret", "HS512");
        var token = Jwts.builder().subject("reader").signWith(key, Jwts.SIG.HS256).compact();
        var error = assertThrows(InvalidCredentialException.class, () -> tokens.verifyClaims(token, "secret", "HS512"));
        assertEquals("The token uses HS256, not HS512.", error.getMessage());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "nonsense", "a.b.c", "eyJhbGciOiJIUzI1NiJ9", "eyJhbGciOiJIUzI1NiJ9.e30", "bnVsbA.eyJzdWIiOiJ4In0.x"})
    void refusesAMalformedToken(String token) {
        var error = assertThrows(BadRequestException.class, () -> tokens.verifyClaims(token, "secret", "HS256"));
        assertEquals("The token is not a valid JWT.", error.getMessage());
    }

    @Test
    void refusesATokenThatCarriesContentInsteadOfClaims() throws Exception {
        var token = tokens.encode(Jwts.builder().content("hello", "text/plain"), "secret", "HS256");
        var error = assertThrows(BadRequestException.class, () -> tokens.verifyClaims(token, "secret", "HS256"));
        assertEquals("The token has no claims.", error.getMessage());
    }

    @Test
    void issuesAndVerifiesAnUnsignedTokenOnRequest() throws Exception {
        var token = tokens.encode(Jwts.builder().subject("reader"), "secret", "none");
        assertTrue(token.endsWith("."));
        var verified = tokens.verifyClaims(token, "secret", "none");
        assertEquals("none", ((Map<?, ?>) verified.get("header")).get("alg"));
        assertEquals("reader", ((Map<?, ?>) verified.get("payload")).get("sub"));
        assertEquals("", verified.get("digest"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"HS256", "RS256", "ES256"})
    void refusesAnUnsignedTokenWhenASignatureWasAskedFor(String algorithm) throws Exception {
        var token = tokens.encode(Jwts.builder().subject("reader"), "secret", "none");
        var error = assertThrows(InvalidCredentialException.class, () -> tokens.verifyClaims(token, "secret", algorithm));
        assertEquals("The token uses none, not " + algorithm + ".", error.getMessage());
    }

    @Test
    void refusesASignedTokenWhenNoneWasAskedFor() throws Exception {
        var token = tokens.encode(Jwts.builder().subject("reader"), "secret", "HS256");
        assertThrows(InvalidCredentialException.class, () -> tokens.verifyClaims(token, "secret", "none"));
    }

    @Test
    void refusesAnExpiredUnsignedToken() throws Exception {
        var token = tokens.encode(Jwts.builder().subject("reader").expiration(new Date(0)), "secret", "none");
        assertThrows(ExpiredJwtException.class, () -> tokens.verifyClaims(token, "secret", "none"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"nonsense", "eyJhbGciOiJIUzI1NiJ9.e30.x"})
    void refusesATokenBeforeBuildingAKeyForIt(String token) {
        tokens.keyService = new KeyService() {
            @Override
            public Key getVerifyingKey(String secret, String algorithm) {
                throw new AssertionError("A key was built for a token that could be refused without one.");
            }
        };
        assertThrows(Exception.class, () -> tokens.verifyClaims(token, "secret", "RS512"));
    }
}
