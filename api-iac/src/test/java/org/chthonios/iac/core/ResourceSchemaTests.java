package org.chthonios.iac.core;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLFactory;
import org.chthonios.iac.AbstractIacServiceTest;
import org.chthonios.iac.conf.ResourceLoader;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import static org.chthonios.core.bus.Headers.IAM_PASSPHRASE;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.MOCK;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = MOCK)
@AutoConfigureMockMvc
@ActiveProfiles("unit-test")
public class ResourceSchemaTests extends AbstractIacServiceTest {

    private final MockMvc mvc;

    public ResourceSchemaTests(@Autowired ObjectMapper objectMapper, @Autowired YAMLFactory yamlFactory,
                               @Autowired ResourceLoader resourceLoader, @Autowired MockMvc mvc) {
        super(objectMapper, yamlFactory, resourceLoader);
        this.mvc = mvc;
    }

    @Test
    public void invalidNamespaceNameFails() throws Exception {
        var resourceContent = """
                apiVersion: iac.chthonios.org/v1
                kind: Namespace
                metadata:
                  name: -My-namespace
                """;

        mvc.perform(MockMvcRequestBuilders.post("/apply")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().is4xxClientError())
                .andExpect(content().string("\"Resource schema validation failed for iac.chthonios.org/v1/Namespace/-My-namespace on verb create, errors are:\\n$.metadata.name: does not match the regex pattern ^[a-zA-Z0-9]([-a-zA-Z0-9]*[a-zA-Z0-9])?$\""));
    }
}
