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
public class RouteAndProducerTests extends AbstractIacServiceTest {

    private final MockMvc mvc;
    private final ResourceRegistry resourceRegistry;

    public RouteAndProducerTests(@Autowired ObjectMapper objectMapper, @Autowired YAMLFactory yamlFactory,
                                 @Autowired ResourceLoader resourceLoader, @Autowired MockMvc mvc,
                                 @Autowired ResourceRegistry resourceRegistry) {
        super(objectMapper, yamlFactory, resourceLoader);
        this.mvc = mvc;
        this.resourceRegistry = resourceRegistry;
    }

    @Test
    public void simplePostRouteSucceeds() throws Exception {
        var resourceContent = """
                apiVersion: iac.chthonios.org/v1
                kind: Route
                metadata:
                  namespace: test-ns
                  name: my-route-2
                spec:
                  id: "my-route-id"
                  dsl : yaml
                  definition:
                    - from:
                        uri: "timer:tick?period=10s"
                        steps:
                          - setBody:
                              constant: "Hello World!"
                          - log: "${body}"
                          - to:
                              uri: "log:test-ns/my-route?level=INFO"
                """;

        var result = mvc.perform(MockMvcRequestBuilders.post("/apply")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        var resource = resourceRegistry.convertResourceType(fromYaml(result));
        Assertions.assertNotNull(resource);
    }

    @Test
    public void simplePostInvalidRouteFails() throws Exception {
        var resourceContent = """
                apiVersion: iac.chthonios.org/v1
                kind: Route
                metadata:
                  namespace: test-ns
                  name: my-route-3
                spec:
                  id: "my-route-id-3"
                  dsl : yaml
                  definition:
                    - from:
                        uri: "timer:tick?period=10s"
                        steps:
                          - setBoody:
                              constant: "Hello World!"
                          - log: "${body}"
                          - to:
                              uri: "log:test-ns/my-route?level=INFO"
                """;

        var resultErr = mvc.perform(MockMvcRequestBuilders.post("/apply")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().is4xxClientError()).andReturn().getResponse().getContentAsString();

        Assertions.assertEquals("\"Failed to create route, error is:\\nUnknown node id: setBoody\\n in file.yaml, line 4, column 7:\\n        - setBoody:\\n          ^\\n\"", resultErr);
    }

    @Test
    public void simpleUpdateInvalidRouteFails() throws Exception {
        var resourceContent = """
                apiVersion: iac.chthonios.org/v1
                kind: Route
                metadata:
                  namespace: test-ns
                  name: my-route-4
                spec:
                  id: "my-route-id-4"
                  dsl : yaml
                  definition:
                    - from:
                        uri: "timer:tick?period=10s"
                        steps:
                          - setBody:
                              constant: "Hello World!"
                          - log: "${body}"
                          - to:
                              uri: "log:test-ns/my-route?level=INFO"
                """;

        var resourceUpdate = """
                apiVersion: iac.chthonios.org/v1
                kind: Route
                metadata:
                  namespace: test-ns
                  name: my-route-4
                spec:
                  id: "my-route-id-4"
                  dsl : yaml
                  definition:
                    - from:
                        uri: "timer:tick?period=10s"
                        steps:
                          - setBoody:
                              constant: "Hello World!"
                          - log: "${body}"
                          - to:
                              uri: "log:test-ns/my-route?level=INFO"
                """;

        mvc.perform(MockMvcRequestBuilders.post("/apply")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        var resultErr = mvc.perform(MockMvcRequestBuilders.post("/apply")
                        .content(resourceUpdate)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().is4xxClientError()).andReturn().getResponse().getContentAsString();

        Assertions.assertEquals("\"Failed to update route, error is:\\nUnknown node id: setBoody\\n in file.yaml, line 4, column 7:\\n        - setBoody:\\n          ^\\n\"", resultErr);
    }


    @Test
    public void simplePostProducerSucceeds() throws Exception {
        var resourceContent = """
                apiVersion: iac.chthonios.org/v1
                kind: Producer
                metadata:
                  namespace: test-ns
                  name: my-producer-1
                spec:
                  uri: "direct:some-route"
                """;

        var result = mvc.perform(MockMvcRequestBuilders.post("/apply")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        var resource = resourceRegistry.convertResourceType(fromYaml(result));
        Assertions.assertNotNull(resource);
    }

    @Test
    public void simplePostProducerRequestSucceed() throws Exception {

        var route = """
                apiVersion: iac.chthonios.org/v1
                kind: Route
                metadata:
                  namespace: test-ns
                  name: my-route-3
                spec:
                  id: "my-route-3"
                  dsl : yaml
                  definition:
                    - from:
                        uri: "direct:my-route-3"
                        id: "my-route-3"
                        steps:
                          - unmarshal:
                             json:
                               library: Jackson
                          - log: "${body}"
                          - to:
                              uri: "log:test-ns/my-route-3?level=INFO"
                          - setBody:
                              simple: '"Hello ${body}!"'
                          - log: "${body}"
                          - to:
                              uri: "log:test-ns/my-route-3?level=INFO"
                """;


        var producer = """
                apiVersion: iac.chthonios.org/v1
                kind: Producer
                metadata:
                  namespace: test-ns
                  name: my-producer-2
                spec:
                  uri: "direct:my-route-3"
                """;

        mvc.perform(MockMvcRequestBuilders.post("/apply")
                        .content(route)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        mvc.perform(MockMvcRequestBuilders.post("/apply")
                        .content(producer)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        Thread.sleep(3000);
        var result = mvc.perform(MockMvcRequestBuilders.post("/namespaces/test-ns/producers/my-producer-2/request")
                        .content("\"underworld\"")
                        .contentType("application/json")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("text/plain"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        Assertions.assertEquals("Hello underworld!", result);
    }
}
