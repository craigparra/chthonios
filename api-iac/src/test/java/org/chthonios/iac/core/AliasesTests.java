package org.chthonios.iac.core;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLFactory;
import org.chthonios.iac.AbstractIacServiceTest;
import org.chthonios.iac.conf.ResourceLoader;
import org.chthonios.iac.model.core.Aliases;
import org.chthonios.iac.model.core.Resource;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.util.List;

import static org.chthonios.core.bus.Headers.IAM_PASSPHRASE;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.MOCK;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = MOCK)
@AutoConfigureMockMvc
@ActiveProfiles("unit-test")
public class AliasesTests extends AbstractIacServiceTest {

    // NOTE: The DB is not reset between these tests

    private final MockMvc mvc;

    public AliasesTests(@Autowired ObjectMapper objectMapper, @Autowired YAMLFactory yamlFactory,
                        @Autowired ResourceLoader resourceLoader, @Autowired MockMvc mvc) {
        super(objectMapper, yamlFactory, resourceLoader);
        this.mvc = mvc;
    }

    @Test
    public void createAliases() throws Exception {
        String resource = """
                apiVersion: iac.chthonios.org/v1
                kind: Aliases
                metadata:
                  name: iac-chthonios-org-v1-CustomResourceDefinition
                spec:
                  apiVersion: iac.chthonios.org/v1
                  kind: CustomResourceDefinition
                  names:
                    - crd
                    - custardResourceDefinition
                """;

        mvc.perform(MockMvcRequestBuilders.post("/apply")
                .content(resource)
                .header(IAM_PASSPHRASE, "changeit")
                .contentType("application/yaml")
        )
                .andExpect(status().isOk());

        String resContent = mvc.perform(MockMvcRequestBuilders.get("/namespaces/default/aliases/iac-chthonios-org-v1-CustomResourceDefinition")
                .header(IAM_PASSPHRASE, "changeit")
                .contentType("application/yaml")
        )
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        Aliases aliases = objectMapper.readValue(resContent, new TypeReference<>(){});

        Assertions.assertEquals("iac.chthonios.org/v1", aliases.getSpec().getApiVersion());
        Assertions.assertEquals("CustomResourceDefinition", aliases.getSpec().getKind());
        Assertions.assertEquals(List.of("crd", "custardresourcedefinition"), aliases.getSpec().getNames());
    }

}
