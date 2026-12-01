package org.chthonios.iac.core;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLFactory;
import org.chthonios.iac.AbstractIacServiceTest;
import org.chthonios.iac.conf.ResourceLoader;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import static org.chthonios.core.bus.Headers.IAM_PASSPHRASE;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.MOCK;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = MOCK)
@AutoConfigureMockMvc
@ActiveProfiles("unit-test")
public class ResourceOutputTransformerTests extends AbstractIacServiceTest {

    private final MockMvc mvc;

    public ResourceOutputTransformerTests(@Autowired ObjectMapper objectMapper, @Autowired YAMLFactory yamlFactory,
                                          @Autowired ResourceLoader resourceLoader, @Autowired MockMvc mvc) {
        super(objectMapper, yamlFactory, resourceLoader);
        this.mvc = mvc;
    }

    @Test
    public void simpleFSSucceeds() throws Exception {
        var resourceContent = """
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-ot-ns
                  name: widget-ot-1
                spec:
                  width: 100
                  height: 200
                  length : 200
                ---
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-ot-ns
                  name: widget-ot-2
                spec:
                  width: 100
                  height: 200
                  length : 200
                """;

        mvc.perform(MockMvcRequestBuilders.post("/apply")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        mvc.perform(MockMvcRequestBuilders.get("/namespaces/test-ot-ns/resources/widget-ot-1")
                        .queryParam("o", "resource=simple(Hello underworld!)")
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        var result = mvc.perform(MockMvcRequestBuilders.get("/namespaces/test-ot-ns/resources")
                        .queryParam("o", "resource=simple(Hello underworld!)")
                        .queryParam("o", "ResultList=simple(${body.spec.items})")
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        var list = fromJson(result);
        Assertions.assertNotNull(list);
    }
}
