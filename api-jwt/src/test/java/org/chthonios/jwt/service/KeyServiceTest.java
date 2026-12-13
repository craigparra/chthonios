package org.chthonios.jwt.service;

import org.chthonios.core.lang.BadRequestException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.crypto.SecretKey;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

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

    @ParameterizedTest
    @CsvSource({"RS256,RSA", "PS256,RSASSA-PSS", "ES256,EC"})
    void exportsOnlyThePublicKeyByDefault(String algorithm, String keyType) throws Exception {
        var pem = keys.exportPem("secret", algorithm, false);
        assertFalse(pem.contains("PRIVATE KEY"));
        var encoded = Base64.getMimeDecoder().decode(pem.replaceAll("-----[A-Z ]+-----", ""));
        var exported = KeyFactory.getInstance(keyType).generatePublic(new X509EncodedKeySpec(encoded));
        assertArrayEquals(keys.getVerifyingKey("secret", algorithm).getEncoded(), exported.getEncoded());
    }

    @Test
    void exportsBothKeysWhenThePrivateKeyIsAskedFor() throws Exception {
        var pem = keys.exportPem("secret", "RS256", true);
        assertTrue(pem.contains("-----BEGIN PRIVATE KEY-----"));
        assertTrue(pem.endsWith(keys.exportPem("secret", "RS256", false)));
    }

    @Test
    void exportsASharedSecretOnlyWhenAskedFor() throws Exception {
        var error = assertThrows(BadRequestException.class, () -> keys.exportPem("secret", "HS256", false));
        assertEquals("HS256 has no public key. Ask for the private key to export its secret.", error.getMessage());
        assertTrue(keys.exportPem("secret", "HS256", true).startsWith("-----BEGIN SECRET KEY-----"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void hasNothingToExportForUnsignedTokens(boolean includePrivate) {
        var error = assertThrows(BadRequestException.class, () -> keys.exportPem("secret", "none", includePrivate));
        assertEquals("The none algorithm has no key.", error.getMessage());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "HS256", "ES512"})
    void acceptsASigningAlgorithmSetting(String algorithm) {
        assertDoesNotThrow(() -> KeyService.requireSigningAlgorithm(algorithm, "some.property"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"none", "RSA256", "hs256"})
    void refusesASettingThatCannotSign(String algorithm) {
        var error = assertThrows(IllegalStateException.class,
                () -> KeyService.requireSigningAlgorithm(algorithm, "some.property"));
        assertTrue(error.getMessage().startsWith(
                "Set some.property to a signing algorithm, not '" + algorithm + "'. Use one of: HS256, "));
    }

    @ParameterizedTest
    @ValueSource(strings = {"RS256", "PS256", "ES256"})
    void buildsAKeyPairOnlyOnce(String algorithm) throws Exception {
        assertSame(keys.getSigningKey("secret", algorithm), keys.getSigningKey("secret", algorithm));
        assertSame(keys.getVerifyingKey("secret", algorithm), keys.getVerifyingKey("secret", algorithm));
        assertNotEquals(keys.getVerifyingKey("secret", algorithm), keys.getVerifyingKey("other", algorithm));
    }
}
