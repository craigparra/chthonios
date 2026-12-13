package org.chthonios.jwt.service;

import org.chthonios.core.lang.BadRequestException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.crypto.SecretKey;
import java.security.PublicKey;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Checks the keys derived from an issuer's passphrase.
 *
 * @since 1.0.0
 */
class KeyServiceTest {

    private final KeyService keys = new KeyService();

    @ParameterizedTest
    @CsvSource({
            "HS256,HmacSHA256", "HS384,HmacSHA384", "HS512,HmacSHA512",
            "RS256,RSA", "RS384,RSA", "RS512,RSA",
            "PS256,RSASSA-PSS", "PS384,RSASSA-PSS", "PS512,RSASSA-PSS",
            "ES256,EC", "ES384,EC", "ES512,EC"})
    void derivesTheRightKindOfKeyEveryTime(String algorithm, String keyType) throws Exception {
        var key = keys.getSigningKey("secret", algorithm);
        assertEquals(keyType, key.getAlgorithm());
        assertArrayEquals(key.getEncoded(), keys.getSigningKey("secret", algorithm).getEncoded());
        assertEquals(algorithm.startsWith("HS"), key instanceof SecretKey);
        assertEquals(!algorithm.startsWith("HS"), keys.getVerifyingKey("secret", algorithm) instanceof PublicKey);
    }

    @ParameterizedTest
    @ValueSource(strings = {"RSA256", "rs256", "password", "EdDSA", ""})
    void refusesAnUnknownAlgorithm(String algorithm) {
        var error = assertThrows(BadRequestException.class, () -> keys.getSigningKey("secret", algorithm));
        assertTrue(error.getMessage().startsWith("Unknown algorithm '" + algorithm + "'. Use one of: none, HS256, "));
    }

    @Test
    void hasNoKeyForUnsignedTokens() {
        var signing = assertThrows(BadRequestException.class, () -> keys.getSigningKey("secret", "none"));
        assertEquals("The none algorithm has no key.", signing.getMessage());
        var verifying = assertThrows(BadRequestException.class, () -> keys.getVerifyingKey("secret", "none"));
        assertEquals("The none algorithm has no key.", verifying.getMessage());
    }
}
