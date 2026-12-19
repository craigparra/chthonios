package org.chthonios.encryption;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.jasypt.registry.AlgorithmRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.util.stream.Stream;

import static org.chthonios.core.bus.Headers.ENCRYPTION_ALGORITHM;
import static org.chthonios.core.bus.Headers.ENCRYPTION_ITERATIONS;
import static org.chthonios.core.bus.Headers.ENCRYPTION_PASSPHRASE;
import static org.chthonios.core.bus.Headers.ENCRYPTION_SALT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.MOCK;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Parameterised matrix tests for encryption and digest algorithm coverage.
 * Every algorithm the service lists for encryption must work.
 *
 * @since 1.0.0
 */
// All four HTTP endpoints must work without an encryption bus consumer.
@SpringBootTest(webEnvironment = MOCK, properties =
        "chthonios.service.encryption.queue.uri.sdk=direct:unused-encryption-sdk?block=false")
@AutoConfigureMockMvc
public class EncryptionAlgorithmMatrixTests {

    @Autowired
    private MockMvc mvc;

    private final ObjectMapper objectMapper = new ObjectMapper();

    // -----------------------------------------------------------------------
    // PBE algorithm matrix — encrypt → decrypt roundtrip
    // -----------------------------------------------------------------------

    static Stream<String> pbeAlgorithms() {
        return AlgorithmRegistry.getAllPBEAlgorithms().stream().map(Object::toString);
    }

    /**
     * Encrypt/decrypt roundtrip for each PBE algorithm.
     * PBE encryption uses a random IV, so ciphertext differs each run —
     * compare the decrypted output to the original input, never the ciphertext.
     */
    @ParameterizedTest(name = "encryptDecryptRoundtrip[{0}]")
    @MethodSource("pbeAlgorithms")
    public void encryptDecryptRoundtrip(String algorithm) throws Exception {
        // Raw plaintext value — formatRequestContent strips JSON quoting on the way in,
        // formatResponseContent adds it back on the way out, so compare at the raw level.
        String rawPlaintext = "hello world";

        // POST /encrypt — body is a plain string (not JSON-quoted) so no stripping occurs
        MvcResult encryptResult = mvc.perform(MockMvcRequestBuilders.post("/encrypt")
                        .content(rawPlaintext)
                        .contentType("text/plain")
                        .header(ENCRYPTION_ALGORITHM, algorithm))
                .andExpect(status().isOk())
                .andReturn();

        // Ciphertext returned as JSON-quoted string: "ciphertext"
        String ciphertextJson = encryptResult.getResponse().getContentAsString();
        assertFalse(ciphertextJson.isBlank(), "Ciphertext must not be blank for algorithm: " + algorithm);
        // Unwrap JSON quoting to get raw Base64 ciphertext for the decrypt POST body
        String ciphertext = objectMapper.readValue(ciphertextJson, String.class);

        // POST /decrypt — send raw ciphertext as plain text
        MvcResult decryptResult = mvc.perform(MockMvcRequestBuilders.post("/decrypt")
                        .content(ciphertext)
                        .contentType("text/plain")
                        .header(ENCRYPTION_ALGORITHM, algorithm))
                .andExpect(status().isOk())
                .andReturn();

        // Response is a JSON-quoted string: "plaintext" — unwrap and compare to original
        String decryptedJson = decryptResult.getResponse().getContentAsString();
        String decrypted = objectMapper.readValue(decryptedJson, String.class);
        assertEquals(rawPlaintext, decrypted,
                "Decrypted value must equal original plaintext for algorithm: " + algorithm);
    }

    /** The default algorithm must keep reading values that were encrypted by earlier versions. */
    @Test
    public void decryptsValuesFromEarlierVersions() throws Exception {
        mvc.perform(MockMvcRequestBuilders.post("/decrypt")
                        .content("2z9J/d8v10jBJpDSV/p9HVDUwORj4uaX")
                        .contentType("text/plain").accept("text/plain")
                        .header(ENCRYPTION_PASSPHRASE, "s3cret"))
                .andExpect(status().isOk())
                .andExpect(content().string("hi there"));
    }

    // -----------------------------------------------------------------------
    // Digest algorithm matrix
    // -----------------------------------------------------------------------

    static Stream<String> digestAlgorithms() {
        return Stream.of(
                "MD5",
                "SHA-256",
                "SHA-512"
        );
    }

    @ParameterizedTest(name = "digestAlgorithmMatrix[{0}]")
    @MethodSource("digestAlgorithms")
    public void digestAlgorithmMatrix(String algorithm) throws Exception {
        MvcResult result = mvc.perform(MockMvcRequestBuilders.post("/digest")
                        .content("digest-me")
                        .contentType("text/plain")
                        .accept("application/json")
                        .header(ENCRYPTION_ALGORITHM, algorithm))
                .andExpect(status().isOk())
                .andReturn();

        String body = result.getResponse().getContentAsString();
        assertFalse(body.isBlank(), "Digest output must not be blank for algorithm: " + algorithm);
        // Response is a JSON-quoted string — unwrap and verify non-empty
        String digest = objectMapper.readValue(body, String.class);
        assertFalse(digest.isBlank(), "Digest string must not be blank for algorithm: " + algorithm);
    }

    // -----------------------------------------------------------------------
    // GET /algorithms endpoint
    // -----------------------------------------------------------------------

    @Test
    public void getAlgorithmsReturnsEncryptAndDigestKeys() throws Exception {
        MvcResult result = mvc.perform(MockMvcRequestBuilders.get("/algorithms")
                        .accept("application/json"))
                .andExpect(status().isOk())
                .andReturn();

        String body = result.getResponse().getContentAsString();
        assertFalse(body.isBlank(), "GET /algorithms response must not be blank");

        JsonNode json = objectMapper.readTree(body);
        assertTrue(json.has("encrypt"), "Response must contain 'encrypt' key");
        assertTrue(json.has("digest"), "Response must contain 'digest' key");
        assertTrue(json.get("encrypt").isArray() && json.get("encrypt").size() > 0,
                "'encrypt' list must be non-empty");
        assertTrue(json.get("digest").isArray() && json.get("digest").size() > 0,
                "'digest' list must be non-empty");
    }

    // -----------------------------------------------------------------------
    // Custom passphrase header — encrypt/decrypt roundtrip
    // -----------------------------------------------------------------------

    @Test
    public void customPassphraseRoundtrip() throws Exception {
        String rawPlaintext = "secret data";
        String customPassphrase = "my-custom-passphrase-123";

        MvcResult encryptResult = mvc.perform(MockMvcRequestBuilders.post("/encrypt")
                        .content(rawPlaintext)
                        .contentType("text/plain")
                        .queryParam("passphrase", "ignored-query-value")
                        .header(ENCRYPTION_PASSPHRASE, customPassphrase))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist(ENCRYPTION_PASSPHRASE))
                .andReturn();

        String ciphertextJson = encryptResult.getResponse().getContentAsString();
        assertFalse(ciphertextJson.isBlank(), "Ciphertext with custom passphrase must not be blank");
        String ciphertext = objectMapper.readValue(ciphertextJson, String.class);

        MvcResult decryptResult = mvc.perform(MockMvcRequestBuilders.post("/decrypt")
                        .content(ciphertext)
                        .contentType("text/plain")
                        .header(ENCRYPTION_PASSPHRASE, customPassphrase))
                .andExpect(status().isOk())
                .andReturn();

        String decryptedJson = decryptResult.getResponse().getContentAsString();
        String decrypted = objectMapper.readValue(decryptedJson, String.class);
        assertEquals(rawPlaintext, decrypted,
                "Decrypted value with custom passphrase must equal original plaintext");
    }

    // -----------------------------------------------------------------------
    // Custom salt and iterations headers for digest
    // -----------------------------------------------------------------------

    @Test
    public void customSaltAndIterationsDigest() throws Exception {
        String content = "digest-content";

        // Digest with custom salt + iterations
        MvcResult customResult = mvc.perform(MockMvcRequestBuilders.post("/digest")
                        .content(content)
                        .contentType("text/plain")
                        .accept("application/json")
                        .header(ENCRYPTION_SALT, "custom-salt-xyz")
                        .header(ENCRYPTION_ITERATIONS, "10"))
                .andExpect(status().isOk())
                .andReturn();

        String customDigest = objectMapper.readValue(
                customResult.getResponse().getContentAsString(), String.class);
        assertFalse(customDigest.isBlank(), "Custom-salt digest must not be blank");

        // Digest with default salt — result must differ from custom-salt digest
        MvcResult defaultResult = mvc.perform(MockMvcRequestBuilders.post("/digest")
                        .content(content)
                        .contentType("text/plain")
                        .accept("application/json"))
                .andExpect(status().isOk())
                .andReturn();

        String defaultDigest = objectMapper.readValue(
                defaultResult.getResponse().getContentAsString(), String.class);

        assertNotEquals(customDigest, defaultDigest,
                "Digest with custom salt must differ from digest with default salt");
    }
}
