package org.chthonios.iac.core;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLFactory;
import org.chthonios.iac.AbstractIacServiceTest;
import org.chthonios.iac.conf.ResourceLoader;
import org.chthonios.iac.service.ResourceRegistry;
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
public class PredicateTests extends AbstractIacServiceTest {

    private final MockMvc mvc;
    private final ResourceRegistry resourceRegistry;

    public PredicateTests(@Autowired ObjectMapper objectMapper, @Autowired YAMLFactory yamlFactory,
                          @Autowired ResourceLoader resourceLoader, @Autowired MockMvc mvc,
                          @Autowired ResourceRegistry resourceRegistry) {
        super(objectMapper, yamlFactory, resourceLoader);
        this.mvc = mvc;
        this.resourceRegistry = resourceRegistry;
    }

    @Test
    public void simplePredicateSucceeds() throws Exception {
        var resourceContent = """
                apiVersion: iac.chthonios.org/v1
                kind: Predicate
                metadata:
                  name: a-first-predicate
                  namespace: test-predicates
                spec:
                  lang: simple
                  expression: |
                   ${body}
                """;

        mvc.perform(MockMvcRequestBuilders.post("/apply")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());


        var result = mvc.perform(MockMvcRequestBuilders.get("/namespaces/test-predicates/predicates/a-first-predicate")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        var resource = resourceRegistry.convertResourceType(fromYaml(result));
        Assertions.assertNotNull(resource);
    }

    @Test
    public void simplePredicateMatches() throws Exception {
        var resourceContent = """
                apiVersion: iac.chthonios.org/v1
                kind: Predicate
                metadata:
                  name: a-second-predicate
                  namespace: test-predicates
                spec:
                  lang: groovy
                  expression: "body[0].metadata.name == 'RHEL-sandbox-server-2'"
                """;
        // note, the yaml content is marshalled as an array
        var vmContent = """
                apiVersion: launch.chthonios.org/v2
                kind: LaunchVirtualMachine
                metadata:
                  namespace: launch-sandbox
                  name: RHEL-sandbox-server-2
                  annotations:
                    here: there
                    one: two
                spec:
                  displayName: Craig's second RHEL sandbox demo
                  buildspec: RHEL9-Base.launch-system
                  cmdbEnvironmentRef: Development.cmdb-system
                """;

        mvc.perform(MockMvcRequestBuilders.post("/apply")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        var result = mvc.perform(MockMvcRequestBuilders.post("/namespaces/test-predicates/predicates/a-second-predicate/matches")
                        .content(vmContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        Assertions.assertEquals("true", result);
    }
}
