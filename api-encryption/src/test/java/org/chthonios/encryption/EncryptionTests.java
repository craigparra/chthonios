package org.chthonios.encryption;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.MOCK;

@SpringBootTest(webEnvironment = MOCK,classes = {})
@AutoConfigureMockMvc
public class EncryptionTests {

    @Autowired
    private MockMvc mvc;

    @Test
    public void simplePOSTencrypt () throws Exception {
        mvc.perform(MockMvcRequestBuilders.post("/encrypt")
                        .content("\"this\"")
                        .contentType("application/json"))
                .andExpect(status().isOk()).andReturn();
    }
    @Test
    public void  simplePOSTdecrypt () throws Exception {
        expect:
        mvc.perform(MockMvcRequestBuilders.post("/decrypt")
                        .content("\"OxyTk9oYb7cCwIwnFr71ig==\"")
                        .contentType("application/json"))
                .andExpect(status().isOk())
                .andExpect(content().string("\"this\""));
    }
    @Test
    public void  simplePOSTdigest () throws Exception {
        expect:
        mvc.perform(MockMvcRequestBuilders.post("/digest").accept("application/json")
                        .content("this")
                        .contentType("application/json"))
                .andExpect(status().isOk())
                .andExpect(content().string("\"r4t9UEk+t3rBA5feOyRo7g==\""));
    }
}
