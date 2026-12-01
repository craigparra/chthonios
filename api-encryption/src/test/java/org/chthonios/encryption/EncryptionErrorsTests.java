package org.chthonios.encryption;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import static org.chthonios.core.bus.Headers.ENCRYPTION_ALGORITHM;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.MOCK;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = MOCK,classes = {})
@AutoConfigureMockMvc
public class EncryptionErrorsTests {

    @Autowired
    private MockMvc mvc;


    @Test
    public void simplePOSTdecryptErrs () throws Exception {
        mvc.perform(MockMvcRequestBuilders.post("/decrypt")
                        .content("\"bad\"")
                        .contentType("application/json"))
                .andExpect(status().is4xxClientError())
                .andExpect(content().string("\"The encryption operation was not possible, most likely an incorrect decrypt passphrase.\""));

    }

    @Test
    public void simplePOSTWrongAlgorithm () throws Exception {
        mvc.perform(MockMvcRequestBuilders.post("/decrypt")
                        .content("\"bad\"")
                        .header(ENCRYPTION_ALGORITHM, "bad")
                        .contentType("application/json"))
                .andExpect(status().is4xxClientError())
                .andExpect(content().string("\"Unsupported encryptor algorithm: bad. Supported algorithms are [PBEWITHHMACSHA1ANDAES_128, PBEWITHHMACSHA1ANDAES_256, PBEWITHHMACSHA224ANDAES_128, PBEWITHHMACSHA224ANDAES_256, PBEWITHHMACSHA256ANDAES_128, PBEWITHHMACSHA256ANDAES_256, PBEWITHHMACSHA384ANDAES_128, PBEWITHHMACSHA384ANDAES_256, PBEWITHHMACSHA512/224ANDAES_128, PBEWITHHMACSHA512/224ANDAES_256, PBEWITHHMACSHA512/256ANDAES_128, PBEWITHHMACSHA512/256ANDAES_256, PBEWITHHMACSHA512ANDAES_128, PBEWITHHMACSHA512ANDAES_256, PBEWITHMD5ANDDES, PBEWITHMD5ANDTRIPLEDES, PBEWITHSHA1ANDDESEDE, PBEWITHSHA1ANDRC2_128, PBEWITHSHA1ANDRC2_40, PBEWITHSHA1ANDRC4_128, PBEWITHSHA1ANDRC4_40].\""));

    }
}
