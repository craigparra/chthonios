package org.chthonios.encryption;

import org.chthonios.core.lang.RemoteException;
import org.chthonios.encryption.sdk.Encryption;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.AutowireCapableBeanFactory;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.util.HashMap;

import static org.chthonios.core.bus.Headers.CLUSTER_PASSPHRASE;
import static org.chthonios.core.bus.Headers.CORRELATION_ID;
import static org.chthonios.core.bus.Headers.ENCRYPTION_OPERATION;
import static org.chthonios.core.bus.Headers.ENCRYPTION_PASSPHRASE;
import static org.chthonios.core.bus.Headers.EXCEPTION;
import static org.chthonios.core.bus.Headers.EXCEPTION_MESSAGE;
import static org.chthonios.core.bus.Headers.IAM_AUTH_SUBJECT;
import static org.chthonios.core.bus.Headers.IAM_TOKEN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.RANDOM_PORT;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ActiveProfiles("http")
@SpringBootTest(webEnvironment = RANDOM_PORT, properties = {
        "chthonios.service.http.url=http://localhost:${local.server.port:0}",
        "chthonios.cluster.passphrase=active-test-key,previous-test-key"
})
@AutoConfigureMockMvc
public class EncryptionTests {

    @LocalServerPort
    private int port;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private AutowireCapableBeanFactory beans;

    /**
     * Round-trips Unicode through the Encryption SDK over HTTP and checks the correlation and
     * exception headers on a route error.
     *
     * @throws Exception if the SDK cannot complete the HTTP exchange
     */
    @Test
    public void sdkCanUseHttpForRequestReply() throws Exception {
        // Resolve the SDK endpoint after the embedded server has bound its random port.
        Encryption encryption = beans.createBean(Encryption.class);
        String plaintext = "Résumé — 波";
        var ciphertext = encryption.encrypt(plaintext, "test-passphrase", null);
        var reply = encryption.decrypt(ciphertext.getBody(), "test-passphrase", null);
        assertEquals(plaintext, reply.getBody());

        var headers = new HashMap<String, String>();
        headers.put(ENCRYPTION_OPERATION, "unknown");
        headers.put(CORRELATION_ID, "sdk-over-http");
        encryption.requestRaw("http://localhost:" + port + "/encryption?httpMethod=POST", headers, "null",
                replyHeaders -> assertEquals("EncryptionOperationSetIncorrectly", replyHeaders.get(EXCEPTION)));
        var error = assertThrows(RemoteException.class, () -> encryption.request(headers, "null"));
        assertEquals("EncryptionOperationSetIncorrectly", error.getRemoteExceptionName());
        assertEquals("sdk-over-http", error.getRemoteCorrelationId());
    }

    /**
     * Verifies that a handled route error arrives as a message reply with the original error body and
     * headers.
     *
     * @throws Exception if the encryption endpoint cannot relay the route reply
     */
    @Test
    public void basePathReturnsTheRouteErrorAsAMessage() throws Exception {
        mvc.perform(MockMvcRequestBuilders.post("/encryption")
                        .header(CLUSTER_PASSPHRASE, "previous-test-key")
                        .contentType("application/json").content("null")
                        .header(ENCRYPTION_OPERATION, "unknown")
                        .header(IAM_AUTH_SUBJECT, "message-subject")
                        .header("Authorization", "Bearer http-only")
                        .header("X-Other", "http-only"))
                .andExpect(status().isOk())
                .andExpect(header().string(EXCEPTION, "EncryptionOperationSetIncorrectly"))
                // Even a cluster peer cannot supply a caller identity.
                .andExpect(header().doesNotExist(IAM_AUTH_SUBJECT))
                .andExpect(header().doesNotExist(IAM_TOKEN))
                .andExpect(header().doesNotExist("X-Other"))
                .andExpect(header().doesNotExist(CLUSTER_PASSPHRASE))
                .andExpect(result -> assertEquals(result.getResponse().getHeader(EXCEPTION_MESSAGE),
                        result.getResponse().getContentAsString()));
    }

    /**
     * Encrypts and decrypts a JSON string on the base path and checks that its JSON quoting survives
     * both calls.
     *
     * @throws Exception if either encryption request cannot be processed
     */
    @Test
    public void basePathRoundTripsCanonicalJson() throws Exception {
        String json = "\"hello\"";
        String encrypted = mvc.perform(MockMvcRequestBuilders.post("/encryption")
                        .header(CLUSTER_PASSPHRASE, "previous-test-key")
                        .contentType("application/json").content(json)
                        .header(ENCRYPTION_OPERATION, "encrypt")
                        .header(ENCRYPTION_PASSPHRASE, "roundtrip-password")
                        .header(CORRELATION_ID, "roundtrip-id"))
                .andExpect(status().isOk())
                .andExpect(header().string(CORRELATION_ID, "roundtrip-id"))
                .andExpect(header().doesNotExist(ENCRYPTION_PASSPHRASE))
                .andReturn().getResponse().getContentAsString();

        mvc.perform(MockMvcRequestBuilders.post("/encryption")
                        .header(CLUSTER_PASSPHRASE, "previous-test-key")
                        .contentType("application/json").content(encrypted)
                        .header(ENCRYPTION_OPERATION, "decrypt")
                        .header(ENCRYPTION_PASSPHRASE, "roundtrip-password"))
                .andExpect(status().isOk())
                .andExpect(content().string(json));
    }

    @Test
    public void simplePOSTencrypt () throws Exception {
        mvc.perform(MockMvcRequestBuilders.post("/encryption/encrypt")
                        .content("\"this\"")
                        .contentType("application/json"))
                .andExpect(status().isOk()).andReturn();
    }
    @Test
    public void  simplePOSTdecrypt () throws Exception {
        expect:
        mvc.perform(MockMvcRequestBuilders.post("/encryption/decrypt")
                        .content("\"OxyTk9oYb7cCwIwnFr71ig==\"")
                        .contentType("application/json"))
                .andExpect(status().isOk())
                .andExpect(content().string("\"this\""));
    }
    @Test
    public void  simplePOSTdigest () throws Exception {
        expect:
        mvc.perform(MockMvcRequestBuilders.post("/encryption/digest").accept("application/json")
                        .content("this")
                        .contentType("application/json"))
                .andExpect(status().isOk())
                .andExpect(content().string("\"r4t9UEk+t3rBA5feOyRo7g==\""));
    }
}
