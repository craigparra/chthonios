package org.chthonios.encryption;

import org.chthonios.encryption.sdk.Encryption;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Checks encryption and digest defaults across the HTTP and bus entry points.
 */
@SpringBootTest(properties = {
        "chthonios.service.encryption.default.passphrase=test-password",
        "chthonios.service.encryption.default.salt=test-salt",
        "chthonios.service.encryption.default.iterations=7"
})
@AutoConfigureMockMvc
class EncryptionDefaultsTests {

    @Autowired
    private Encryption encryption;

    @Autowired
    private MockMvc mvc;

    /**
     * Compares the HTTP and SDK digests with a digest using explicit salt and iteration settings.
     *
     * @throws Exception if digest generation or the HTTP request fails
     */
    @Test
    void httpAndRouteUseConfiguredDigestDefaults() throws Exception {
        String expected = encryption.digest("payload", "test-salt", "7", null).getBody();
        assertEquals(expected, encryption.digest("payload", "", "", null).getBody());
        mvc.perform(post("/digest").contentType("text/plain").accept("text/plain").content("payload"))
                .andExpect(status().isOk())
                .andExpect(content().string(expected));
    }

    /**
     * Decrypts SDK ciphertext through both entry points using the configured passphrase.
     *
     * @throws Exception if the SDK or HTTP endpoint cannot process the ciphertext
     */
    @Test
    void httpAndRouteUseConfiguredPassphrase() throws Exception {
        String ciphertext = encryption.encrypt("payload", "", null).getBody();
        assertEquals("payload", encryption.decrypt(ciphertext, "test-password", null).getBody());
        mvc.perform(post("/decrypt").contentType("text/plain").accept("text/plain").content(ciphertext))
                .andExpect(status().isOk())
                .andExpect(content().string("payload"));
    }
}
