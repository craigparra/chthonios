package org.chthonios.cache;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import static org.chthonios.core.bus.Headers.CORRELATION_ID;
import static org.chthonios.core.bus.Headers.ENCRYPTION_PASSPHRASE;
import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.MOCK;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = MOCK, properties =
        "chthonios.service.cache.queue.uri.sdk=direct:unused-cache-sdk?block=false")
@AutoConfigureMockMvc
@ActiveProfiles(PROFILE_IN_MEMORY)
public class CacheErrorsTests {


    @Autowired
    private MockMvc mvc;

    @AfterEach
    public void cleanup() throws Exception {
        mvc.perform(MockMvcRequestBuilders.get("/clear/ns")).andExpect(status().isOk());
    }


    /**
     * Exercises cache access over REST with a passphrase header and checks that invalid credentials
     * are rejected.
     *
     * @throws Exception if the cache request cannot be processed
     */
    @Test
    public void namespaceAccessWorksWithoutTheCacheSdk() throws Exception {
        String payload = "{\"items\":[1,2]}";
        mvc.perform(MockMvcRequestBuilders.post("/put/ns/key")
                        .queryParam("passphrase", "ignored")
                        .header(ENCRYPTION_PASSPHRASE, "ns")
                        .header(CORRELATION_ID, "cache-test")
                        .contentType("application/json").content(payload))
                .andExpect(status().isOk())
                .andExpect(header().string(CORRELATION_ID, "cache-test"))
                .andExpect(header().doesNotExist(ENCRYPTION_PASSPHRASE))
                .andExpect(content().json(payload));

        mvc.perform(MockMvcRequestBuilders.get("/get/ns/key").queryParam("passphrase", "wrong"))
                .andExpect(status().isUnauthorized());

        mvc.perform(MockMvcRequestBuilders.get("/get/ns/key"))
                .andExpect(status().isOk())
                .andExpect(content().json(payload));
    }

    /** An empty list gives an empty reply, as a missing key does. */
    @ParameterizedTest
    @ValueSource(strings = {"pop", "dequeue", "first", "last"})
    public void readingAnEmptyListIsEmpty(String operation) throws Exception {
        mvc.perform(MockMvcRequestBuilders.get("/" + operation + "/ns").accept("text/plain"))
                .andExpect(status().isOk())
                .andExpect(content().string(""));
    }

    @Test
    public void badIndexGetFromList () throws Exception {
        mvc.perform(MockMvcRequestBuilders.get("/get/ns/index/0")
                        .contentType("application/json"))
                .andExpect(status().is5xxServerError())
                .andExpect(content().string("\"Index 0 out of bounds for length 0\""));

    }

}
