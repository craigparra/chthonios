package org.chthonios.core.api;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.json.JsonMapper;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Checks that an upload without its file is refused as the caller's mistake. */
class AbstractApiUploadTest {
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new UploadApi()).build();

    @Test
    void refusesAFormWithoutTheFile() throws Exception {
        mvc.perform(multipart("/upload").file("other", new byte[0])).andExpect(status().isBadRequest());
    }

    @Test
    void refusesABodyThatIsNotAForm() throws Exception {
        mvc.perform(post("/upload").contentType("application/json").content("{}")).andExpect(status().isBadRequest());
    }

    @RestController
    private static class UploadApi extends AbstractApi {
        UploadApi() { objectMapper = new JsonMapper(); }

        @Override protected String getAudience() { return "test"; }

        @PostMapping("/upload")
        public void upload(@RequestParam("file") MultipartFile file) { }
    }
}
