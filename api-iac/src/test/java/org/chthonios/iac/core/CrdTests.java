package org.chthonios.iac.core;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLFactory;
import org.chthonios.iac.AbstractIacServiceTest;
import org.chthonios.iac.model.core.ResourceList;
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
@ActiveProfiles("in-memory")
public class CrdTests extends AbstractIacServiceTest {

    private final MockMvc mvc;
    private final ResourceRegistry resourceRegistry;

    public CrdTests(@Autowired ObjectMapper objectMapper, @Autowired YAMLFactory yamlFactory, @Autowired MockMvc mvc,
                    @Autowired ResourceRegistry resourceRegistry) {
        super(objectMapper, yamlFactory);
        this.mvc = mvc;
        this.resourceRegistry = resourceRegistry;
    }

    @Test
    public void simplePostCrdSucceeds() throws Exception {
        var resourceContent = """
                apiVersion: iac.chthonios.org/v1
                kind: CustomResourceDefinition
                metadata:
                  name: Widget
                spec:
                  apiVersion: 'test.chthonios.org/v1'
                  kind: 'Widget'
                  schema:
                    type: 'https://json-schema.org/draft/2020-12/schema'
                    schema:
                        $id: 'https://iac.chthonios.org/json-schemas/test-chthonios-org-v1-Widget'
                        $schema: 'https://json-schema.org/draft/2020-12/schema'
                        title: 'test.chthonios.org/v1/ResourceSchema/Widget'
                        type: object
                        additionalProperties: false
                        properties:
                          apiVersion:
                            const: 'test.chthonios.org/v1'
                          kind:
                            const: 'Widget'
                          metadata:
                            type: object
                            additionalProperties: false
                            properties:
                              namespace:
                                type: string
                                maxLength: 512
                              name:
                                type: string
                                maxLength: 512
                              labels:
                                type: ["object", "null"]
                                additionalProperties:
                                  type: string
                              annotations:
                                type: ["object", "null"]
                                additionalProperties:
                                  type: string
                          spec:
                            type: object
                            properties:
                              height:
                                type: integer
                              width:
                                type: integer
                              length:
                                type: integer
                """;

        var result = mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        var rs = mvc.perform(MockMvcRequestBuilders.get("/namespaces/default/resource-schemas/test-chthonios-org-v1-Widget")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        var js = mvc.perform(MockMvcRequestBuilders.get("/json-schemas/test-chthonios-org-v1-Widget")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var ag = mvc.perform(MockMvcRequestBuilders.get("/namespaces/default/api-groups")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        var resource = resourceRegistry.convertResourceTypes(fromJson(result));
        resourceRegistry.convertResourceTypes(fromJson(rs));
        fromJson(js);
        resourceRegistry.convertResourceTypes(fromJson(ag));
        Assertions.assertNotNull(resource);
    }

    /**
     * Builds a custom resource definition fixture with the requested API version, kind and aliases.
     *
     * @param apiVersion API group and version
     * @param kind resource kind
     * @param aliases YAML alias list
     * @return the YAML definition
     */
    private static String crd(String apiVersion, String kind, String aliases) {
        var id = apiVersion.replace(".", "-").replace("/", "-") + "-" + kind;
        return """
                apiVersion: iac.chthonios.org/v1
                kind: CustomResourceDefinition
                metadata:
                  name: %2$s
                spec:
                  apiVersion: '%1$s'
                  kind: '%2$s'
                  aliases: %3$s
                  schema:
                    type: 'https://json-schema.org/draft/2020-12/schema'
                    schema:
                        $id: 'https://iac.chthonios.org/json-schemas/%4$s'
                        $schema: 'https://json-schema.org/draft/2020-12/schema'
                        type: object
                """.formatted(apiVersion, kind, aliases, id);
    }

    /**
     * Applies a YAML fixture through the resource API and verifies HTTP success.
     *
     * @param content YAML document to apply
     * @throws Exception if the resource API cannot process the YAML document
     */
    private void applyYaml(String content) throws Exception {
        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(content)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());
    }

    /**
     * Fetches an IAC resource and verifies the expected HTTP status.
     *
     * @param path resource request path
     * @param expected expected HTTP status
     * @return the response body as text
     * @throws Exception if the resource cannot be queried or the response body cannot be read
     */
    private String getStatus(String path, int expected) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.get(path)
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
    }

    /**
     * Checks that removing the final definition deletes its generated schema, API group and aliases.
     *
     * @throws Exception if the definition cannot be applied, deleted or queried
     */
    @Test
    public void deleteCrdWithSchemaRemovesSchemaApiGroupAndAliases() throws Exception {
        applyYaml(crd("uninstall.chthonios.org/v1", "Gizmo", "['gizmo', 'gizmos']"));
        getStatus("/namespaces/default/resource-schemas/uninstall-chthonios-org-v1-Gizmo", 200);
        getStatus("/namespaces/default/api-groups/uninstall.chthonios.org", 200);
        getStatus("/namespaces/default/Aliases/uninstall-chthonios-org-v1-Gizmo", 200);

        mvc.perform(MockMvcRequestBuilders.delete("/namespaces/default/CustomResourceDefinition/Gizmo")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        getStatus("/namespaces/default/resource-schemas/uninstall-chthonios-org-v1-Gizmo", 404);
        getStatus("/namespaces/default/api-groups/uninstall.chthonios.org", 404);
        getStatus("/namespaces/default/Aliases/uninstall-chthonios-org-v1-Gizmo", 404);
    }

    /**
     * Checks that deleting one definition preserves the API group used by the remaining definitions.
     *
     * @throws Exception if the definitions or their shared API group cannot be accessed
     */
    @Test
    public void deleteOneCrdKeepsApiGroupForTheOthers() throws Exception {
        applyYaml(crd("shared.chthonios.org/v1", "Sprocket", "[]"));
        applyYaml(crd("shared.chthonios.org/v1", "Cog", "[]"));

        mvc.perform(MockMvcRequestBuilders.delete("/namespaces/default/CustomResourceDefinition/Sprocket")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        var group = getStatus("/namespaces/default/api-groups/shared.chthonios.org", 200);
        Assertions.assertTrue(group.contains("Cog"), group);
        Assertions.assertFalse(group.contains("Sprocket"), group);
    }

    /**
     * Checks that editing the definition updates its generated aliases and removes obsolete aliases.
     *
     * @throws Exception if the definition cannot be updated or its aliases queried
     */
    @Test
    public void updateCrdAliasesUpdatesAndRemovesAliases() throws Exception {
        applyYaml(crd("aliased.chthonios.org/v1", "Widgetron", "['widgetron']"));
        applyYaml(crd("aliased.chthonios.org/v1", "Widgetron", "['widgetron', 'widgetrons']"));
        var aliases = getStatus("/namespaces/default/Aliases/aliased-chthonios-org-v1-Widgetron", 200);
        Assertions.assertTrue(aliases.contains("widgetrons"), aliases);

        applyYaml(crd("aliased.chthonios.org/v1", "Widgetron", "[]"));
        getStatus("/namespaces/default/Aliases/aliased-chthonios-org-v1-Widgetron", 404);
    }

    @Test
    public void simpleUpdateCrdSucceeds() throws Exception {
        var resourceContent = """
                apiVersion: iac.chthonios.org/v1
                kind: CustomResourceDefinition
                metadata:
                  name: Widget2
                spec:
                  apiVersion: 'test.chthonios.org/v1'
                  kind: 'Widget2'
                  aliases: ['w2']
                  schema:
                    type: 'https://json-schema.org/draft/2020-12/schema'
                    schema:
                        $id: 'https://iac.chthonios.org/json-schemas/test-chthonios-org-v1-Widget2'
                        $schema: 'https://json-schema.org/draft/2020-12/schema'
                        title: 'test.chthonios.org/v1/ResourceSchema/Widget2'
                        type: object
                        additionalProperties: false
                        properties:
                          apiVersion:
                            const: 'test.chthonios.org/v1'
                          kind:
                            const: 'Widget2'
                          metadata:
                            type: object
                            additionalProperties: false
                            properties:
                              namespace:
                                type: string
                                maxLength: 512
                              name:
                                type: string
                                maxLength: 512
                              labels:
                                type: ["object", "null"]
                                additionalProperties:
                                  type: string
                              annotations:
                                type: ["object", "null"]
                                additionalProperties:
                                  type: string
                          spec:
                            type: object
                            properties:
                              height:
                                type: integer
                              width:
                                type: integer
                              length:
                                type: integer
                """;

        var updatedContent = """
                apiVersion: iac.chthonios.org/v1
                kind: CustomResourceDefinition
                metadata:
                  name: Widget2
                spec:
                  apiVersion: 'test.chthonios.org/v1'
                  kind: 'Widget2'
                  aliases: ['w2','widgets2']
                  schema:
                    type: 'https://json-schema.org/draft/2020-12/schema'
                    schema:
                        $id: 'https://iac.chthonios.org/json-schemas/test-chthonios-org-v1-Widget2'
                        $schema: 'https://json-schema.org/draft/2020-12/schema'
                        title: 'test.chthonios.org/v1/ResourceSchema/Widget2'
                        type: object
                        additionalProperties: false
                        properties:
                          apiVersion:
                            const: 'test.chthonios.org/v1'
                          kind:
                            const: 'Widget2'
                          metadata:
                            type: object
                            additionalProperties: false
                            properties:
                              namespace:
                                type: string
                                maxLength: 512
                              name:
                                type: string
                                maxLength: 512
                              labels:
                                type: ["object", "null"]
                                additionalProperties:
                                  type: string
                              annotations:
                                type: ["object", "null"]
                                additionalProperties:
                                  type: string
                          spec:
                            type: object
                            properties:
                              height:
                                type: integer
                              width:
                                type: integer
                              length:
                                type: integer
                """;


        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        var result = mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(updatedContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        var resource = resourceRegistry.convertResourceType(fromJson(result));
        Assertions.assertNotNull(resource);
    }

//    @Test
    public void simpleAdviceSucceeds() throws Exception {
        var content = """
                ---
                apiVersion: iac.chthonios.org/v1
                kind: Route
                metadata:
                  namespace: test-crd-advice
                  name: my-advice-route
                spec:
                  id: "my-route-id"
                  dsl : yaml
                  definition:
                    - from:
                        uri: "direct:advice-1"
                        steps:
                          - to: log:rcdtest
                          - unmarshal:
                              json: {}
                          - setBody:
                              groovy: |
                                body.metadata.annotations['uri'] = 'hello uri'
                                result = body
                          - marshal:
                              json: {}
                ---
                apiVersion: iac.chthonios.org/v1
                kind: Route
                metadata:
                  namespace: test-crd-advice
                  name: my-advice-route-2
                spec:
                  id: "my-route-id-2"
                  dsl : yaml
                  definition:
                    - from:
                        uri: "direct:advice-2"
                        steps:
                         - unmarshal:
                             json: {}
                         - setBody:
                             groovy: |
                               body.metadata.annotations['routeRef'] = 'hello routeRef'
                               result = body
                         - marshal:
                             json: {}
                ---
                apiVersion: iac.chthonios.org/v1
                kind: RuleSet
                metadata:
                  namespace: test-crd-advice
                  name: my-ruleset
                spec: |
                  import org.chthonios.iac.model.core.Resource
                
                  declare Resource
                      @role( event )
                  end
                  rule "the-first-ruleSet-of-rules-club"
                  when
                     thing : Resource()
                  then
                      thing.getMetadata().getAnnotations().put("rulesetRef","Hello RuleSetRef");
                  end
                ---
                apiVersion: iac.chthonios.org/v1
                kind: Expression
                metadata:
                  name: my-expression
                  namespace: test-crd-advice
                spec:
                  lang: groovy
                  expression: |
                    body.metadata.annotations['expressionRef'] = 'hello expressionRef'
                    result = body
                ---
                apiVersion: iac.chthonios.org/v1
                kind: CustomResourceDefinition
                metadata:
                  name: Thing
                spec:
                  apiVersion: advice.chthonios.org/v1
                  kind: Thing
                  advice:
                    - advice: before
                      verbs: [create,update]
                      actions:
                        - uri: direct:advice-1
                          expression:
                            lang: groovy
                            expression: |
                              body.metadata.annotations['expression'] = 'hello expression'
                              result = body
                          ruleSet: |
                            import org.chthonios.iac.model.core.Resource
                
                            declare Resource
                                @role( event )
                            end
                            rule "the-first-ruleSet-of-rules-club"
                            when
                               thing : Resource()
                            then
                                thing.getMetadata().getAnnotations().put("ruleset","Hello RuleSet");
                            end
                          routeRef: my-advice-route-2.test-crd-advice
                          expressionRef: my-expression.test-crd-advice
                          ruleSetRef: my-ruleset.test-crd-advice
                """;
        var thing =
                """        
                        apiVersion: advice.chthonios.org/v1
                        kind: Thing
                        metadata:
                          namespace: test-crd-advice
                          name: my-thing
                          annotations:
                            a: b
                        """;

        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(content)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        var result = mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(thing)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        var resource = (ResourceList) resourceRegistry.convertResourceType(fromJson(result));
        Assertions.assertNotNull(resource);
        Assertions.assertEquals("Hello RuleSet", resource.getSpec().getItems().getFirst().getMetadata().getAnnotations().get("ruleset"));
        Assertions.assertEquals("hello routeRef", resource.getSpec().getItems().getFirst().getMetadata().getAnnotations().get("routeRef"));
        Assertions.assertEquals("hello expressionRef", resource.getSpec().getItems().getFirst().getMetadata().getAnnotations().get("expressionRef"));
        Assertions.assertEquals("Hello RuleSetRef", resource.getSpec().getItems().getFirst().getMetadata().getAnnotations().get("rulesetRef"));
    }
}
