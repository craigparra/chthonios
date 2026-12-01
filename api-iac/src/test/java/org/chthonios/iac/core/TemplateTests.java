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
public class TemplateTests extends AbstractIacServiceTest {

    // NOTE: The DB is not reset between these tests

    private final MockMvc mvc;

    public TemplateTests(@Autowired ObjectMapper objectMapper, @Autowired YAMLFactory yamlFactory,
                         @Autowired ResourceLoader resourceLoader, @Autowired MockMvc mvc) {
        super(objectMapper, yamlFactory, resourceLoader);
        this.mvc = mvc;
    }

    @Test
    public void createTemplate() throws Exception {
        String resource = """
                apiVersion: iac.chthonios.org/v1
                kind: Template
                metadata:
                  namespace: test-ns
                  name: basicReleaseTemplate
                spec:
                  type: thymeleaf
                  mode: text
                  contentType: text/plain
                  definition: |
                    A message from [(${team.name})]:
                
                    Release [(${name})] has been completed successfully
                
                    [(${description})]
                
                    Change Details:
                    * Change Request [(${changeRequestNo})]
                
                    Any questions, keep them to yourself :)
                """;

        mvc.perform(MockMvcRequestBuilders.post("/apply")
                .content(resource)
                .contentType("application/yaml")
                .header(IAM_PASSPHRASE, "changeit")
        )
                .andExpect(status().isOk());

        String body = """
                {
                    "id": "ce7bc8d3-ae39-48ad-aae5-a092c3ef53c7",
                    "name": "Release v1.2",
                    "description": "Centred divs",
                    "expectedGoLive": "2025-05-16T00:54:00Z",
                    "actualGoLive": null,
                    "regulated": true,
                    "workItemGroupId": 15982,
                    "changeRequestNo": "CHG1234567890",
                    "changeRequestSysId": "dunno",
                    "status": "Overdue",
                    "team": {
                        "id": "49cfb1a9-0aa7-416a-85d4-423e943be50e",
                        "name": "Chthonios"
                    }
                }
                """;

        String resContent = mvc.perform(MockMvcRequestBuilders.post("/namespaces/test-ns/Template/basicReleaseTemplate/process")
                .content(body)
                .contentType("application/json")
                .header(IAM_PASSPHRASE, "changeit")
                .accept("text/plain")
        )
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        Assertions.assertTrue(resContent.contains("Chthonios"));
        Assertions.assertTrue(resContent.contains("Centred divs"));
        Assertions.assertTrue(resContent.contains("CHG1234567890"));
    }

    @Test
    public void processTemplateWithLoop() throws Exception {
        String resource = """
                apiVersion: iac.chthonios.org/v1
                kind: Template
                metadata:
                  namespace: test-ns
                  name: withResourceTemplate
                spec:
                  type: thymeleaf
                  mode: text
                  contentType: text/plain
                  definition: |
                    Here are the Resources you provided:
                    [# th:each="resource : ${spec.items}"]
                     - '[(${resource.apiVersion})]/[(${resource.kind})]' with name '[(${resource.metadata.name})]'
                    [/]
                """;

        String resContent = mvc.perform(MockMvcRequestBuilders.post("/apply")
                .content(resource)
                .contentType("application/yaml")
                .header(IAM_PASSPHRASE, "changeit")
        )
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        var servletResponse = mvc.perform(MockMvcRequestBuilders.post("/namespaces/test-ns/Template/withResourceTemplate/process")
                .contentType("application/json")
                .content(resContent)
                .accept("application/json")
                .header(IAM_PASSPHRASE, "changeit")
        )
                .andExpect(status().isOk())
                .andReturn().getResponse();

        Assertions.assertEquals("text/plain", servletResponse.getHeader("Content-Type"));
        Assertions.assertTrue(servletResponse.getContentAsString().contains("iac.chthonios.org/v1"));
        Assertions.assertTrue(servletResponse.getContentAsString().contains("Template"));
        Assertions.assertTrue(servletResponse.getContentAsString().contains("withResourceTemplate"));
    }
}
