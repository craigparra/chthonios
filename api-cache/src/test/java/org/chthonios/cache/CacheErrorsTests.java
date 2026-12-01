package org.chthonios.cache;

import org.chthonios.cache.sdk.Cache;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import static org.chthonios.core.conf.Properties.PROFILE_UNIT_TEST;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.MOCK;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = MOCK,classes = {})
@AutoConfigureMockMvc
@ActiveProfiles(PROFILE_UNIT_TEST)
public class CacheErrorsTests {


    @Autowired
    private MockMvc mvc;

    @Autowired Cache Cache;
    @AfterEach
    public void cleanup() throws Exception {
        Cache.clear("ns","ns","ns","1");
    }


    @Test
    public void badIndexGetFromList () throws Exception {
        mvc.perform(MockMvcRequestBuilders.get("/get/ns/index/0")
                        .contentType("application/json"))
                .andExpect(status().is5xxServerError())
                .andExpect(content().string("\"Index 0 out of bounds for length 0\""));

    }

}
