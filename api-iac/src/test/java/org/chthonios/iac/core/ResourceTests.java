package org.chthonios.iac.core;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLFactory;
import org.chthonios.iac.AbstractIacServiceTest;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.ResourceList;
import org.chthonios.iac.model.core.ResourceSelectors;
import org.chthonios.iac.service.ResourceRegistry;
import org.chthonios.iac.service.ResourceService;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.util.Map;

import static org.chthonios.core.bus.Headers.IAM_PASSPHRASE;
import static org.chthonios.core.conf.Components.IAC_RESOURCE_SERVICE;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.MOCK;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = MOCK)
@AutoConfigureMockMvc
@ActiveProfiles("in-memory")
public class ResourceTests extends AbstractIacServiceTest {

    private final MockMvc mvc;
    private final ResourceService resourceService;
    private final ResourceRegistry resourceRegistry;

    public ResourceTests(@Autowired ObjectMapper objectMapper, @Autowired YAMLFactory yamlFactory, @Autowired MockMvc mvc,
                         @Autowired @Qualifier(IAC_RESOURCE_SERVICE) ResourceService resourceService,
                         @Autowired ResourceRegistry resourceRegistry) {
        super(objectMapper, yamlFactory);
        this.mvc = mvc;
        this.resourceService = resourceService;
        this.resourceRegistry = resourceRegistry;
    }

    @Test
    public void oldApplyEndpointIsRemoved() throws Exception {
        mvc.perform(MockMvcRequestBuilders.post("/apply")
                        .contentType("application/json")
                        .content("{}"))
                .andExpect(status().isNotFound());
    }

    @Test
    public void simplePostUnsupportedResourceFails() throws Exception {
        var resourceContent = """
                apiVersion: iac.chthonios.org/v1
                kind: SomeVagueThing
                metadata:
                  namespace: anamespace
                  name: aname
                """;

        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .accept("application/json"))
                .andExpect(status().is4xxClientError())
                .andExpect(content().string("\"Could not find Resource subclass or CRD for 'iac.chthonios.org/v1/SomeVagueThing'\""));
    }

    @Test
    public void simpleGetNamespaceSucceeds() throws Exception {
        var resourceContent = """
                apiVersion: iac.chthonios.org/v1
                kind: Namespace
                metadata:
                  name: namespace-2
                """;

        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());
        mvc.perform(MockMvcRequestBuilders.get("/namespaces/default/namespace/namespace-2")
                        .accept("application/json"))
                .andExpect(status().isOk());
    }

    @Test
    public void simplePostResourceSucceeds() throws Exception {
        var resourceContent = """
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-ns
                  name: my-widget
                spec:
                  width: 100
                  height: 200
                  length : 200
                """;

        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());
    }

    @Test
    public void simplePostMultiResourceSucceeds() throws Exception {
        var resourceContent = """
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-ns
                  name: widget-2
                spec:
                  width: 100
                  height: 200
                  length : 200
                ---
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-ns
                  name: widget-3
                spec:
                  width: 100
                  height: 200
                  length : 200
                """;

        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());
    }

    @Test
    public void simplePostResourceCreatesNamespace() throws Exception {
        var resourceContent = """
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: namespace-3
                  name: my-widget
                spec:
                  width: 100
                  height: 200
                  length : 200
                """;

        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        mvc.perform(MockMvcRequestBuilders.get("/namespaces/default/namespace/namespace-3")
                        .accept("application/json"))
                .andExpect(status().isOk());
    }

    @Test
    public void simpleDeleteResourceSucceeds() throws Exception {
        var resourceContent = """
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-ns
                  name: widget-4
                spec:
                  width: 100
                  height: 200
                  length : 200
                """;

        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        mvc.perform(MockMvcRequestBuilders.delete("/namespaces/test-ns/resources/widget-4")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        mvc.perform(MockMvcRequestBuilders.get("/namespaces/test-ns/resources/widget-4")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .accept("application/json"))
                .andExpect(status().is4xxClientError())
                .andExpect(content().string("\"No resource found for iac.chthonios.org/v1/Resource with name widget-4\""));
    }

    @Test
    public void simpleMoveResourceSucceeds ()  throws Exception {
        var resourceContent =
                """
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-move
                  name: my-widget
                spec:
                  width: 100
                  height: 200
                  length : 200
                """;

        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        ThreadLocalState.headers.get().put(IAM_PASSPHRASE, "changeit");

        mvc.perform(MockMvcRequestBuilders.post("/namespaces/test-move/resources/my-widget/to/moved-widget")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        mvc.perform(MockMvcRequestBuilders.get("/namespaces/test-move/resources/moved-widget")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk())
        ;

        mvc.perform(MockMvcRequestBuilders.post("/namespaces/test-move/resources/moved-widget/to/test-move-2/my-widget")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        mvc.perform(MockMvcRequestBuilders.get("/namespaces/test-move-2/resources/my-widget")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk())
        ;

    }


    @Test
    public void simpleMoveResourceThrows ()  throws Exception {
        var resourceContent =
                """
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-move-fail
                  name: my-widget
                spec:
                  width: 100
                  height: 200
                  length : 200
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-move-fail
                  name: my-widget-2
                spec:
                  width: 100
                  height: 200
                  length : 200
                """;

        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());


        Assertions.assertThrows(BadRequestException.class, () -> {
            ThreadLocalState.headers.get().put(IAM_PASSPHRASE, "changeit");
            resourceService.move("iac.chthonios.org/v1","test-move-fail","Resource","my-widget","my-widget-2");
        });
    }

    @Test
    public void simplePostUnnamedResourceGeneratesName() throws Exception {
        var resourceContent = """
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: default
                """;

        var result = mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        var resource = (ResourceList)resourceRegistry.convertResourceType(fromJson(result));
        Assertions.assertNotNull(resource.getSpec().getItems().getFirst().getMetadata().getName());
    }

    @ParameterizedTest
    @CsvSource({"annotations,true", "annotations,false", "labels,true", "labels,false"})
    void metadataPreviewsLeaveStoredMetadataUnchanged(String field, boolean singleKey) throws Exception {
        String name = "preview-" + field + "-" + singleKey;
        String path = "/namespaces/test-ns/resources/" + name;
        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content("""
                                apiVersion: iac.chthonios.org/v1
                                kind: Resource
                                metadata:
                                  namespace: test-ns
                                  name: %s
                                  labels: {stage: original}
                                  annotations: {stage: original}
                                spec: {width: 100}
                                """.formatted(name))
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit"))
                .andExpect(status().isOk());

        var before = storedMetadata(path);
        // Use the service directly. HTTP sets a second dry-run flag in the repository's thread-local state.
        String key = singleKey ? "stage" : null;
        Object value = singleKey ? "preview" : Map.of("stage", "preview", "another", "value");
        JsonNode preview;
        try {
            ThreadLocalState.headers.get().put(IAM_PASSPHRASE, "changeit");
            var selectors = ResourceSelectors.emptySet();
            Object result = field.equals("annotations")
                    ? resourceService.annotate("iac.chthonios.org/v1", "test-ns", "Resource", name, key, value, true, selectors)
                    : resourceService.label("iac.chthonios.org/v1", "test-ns", "Resource", name, key, value, true, selectors);
            preview = objectMapper.valueToTree(result).get("metadata").get(field);
        } finally {
            ThreadLocalState.clear();
        }
        Assertions.assertEquals("preview", preview.get("stage").asString());
        if (!singleKey) Assertions.assertEquals("value", preview.get("another").asString());
        Assertions.assertEquals(before, storedMetadata(path));
    }

    private JsonNode storedMetadata(String path) throws Exception {
        var reply = mvc.perform(MockMvcRequestBuilders.get(path)
                        .header(IAM_PASSPHRASE, "changeit").accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse();
        return objectMapper.readTree(reply.getContentAsString()).get("metadata");
    }

    @Test
    public void simpleAddLabelSucceeds() throws Exception {
        var resourceContent = """
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-ns
                  name: widget-5
                spec:
                  width: 100
                  height: 200
                  length : 200
                """;

        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());


        var resp = mvc.perform(MockMvcRequestBuilders.post("/namespaces/test-ns/resources/widget-5/-/labels")
                        .content("\"avalue\"")
                        .contentType("application/json")
                        .queryParam("key", "a/key")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        Resource resourceOk = (Resource) resourceRegistry.convertResourceType(fromJson(resp));
        Assertions.assertEquals("avalue", resourceOk.getMetadata().getLabels().get("a/key"));
    }

    @Test
    public void simpleAddAnnotationSucceeds() throws Exception {
        var resourceContent = """
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-ns
                  name: widget-6
                spec:
                  width: 100
                  height: 200
                  length : 200
                """;

        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());


        var resp = mvc.perform(MockMvcRequestBuilders.post("/namespaces/test-ns/resources/widget-6/-/annotations")
                        .content("\"avalue\"")
                        .contentType("application/json")
                        .header(IAM_PASSPHRASE, "changeit")
                        .queryParam("key", "a/key")
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        Resource resourceOk = (Resource) resourceRegistry.convertResourceType(fromJson(resp));
        Assertions.assertEquals("avalue", resourceOk.getMetadata().getAnnotations().get("a/key"));
    }

    @Test
    public void simpleTransformSucceeds() throws Exception {
        var resourceContent = """
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-ns
                  name: widget-10
                spec:
                  width: 100
                  height: 200
                  length : 200
                """;

        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());


        var resp = mvc.perform(MockMvcRequestBuilders.post("/namespaces/test-ns/resources/widget-10/-/transform")
                        .header(IAM_PASSPHRASE, "changeit")
                        .queryParam("o", "groovy(body.spec.width = body.spec.width + 1; result = body)")
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        Resource resourceOk = (Resource) resourceRegistry.convertResourceType(fromJson(resp));
        Assertions.assertEquals(101, ((Map<String,Object>)resourceOk.getSpec()).get("width"));
    }

    @Test
    public void multiAddAnnotationSucceeds() throws Exception {
        var resourceContent = """
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-ns
                  name: widget-11
                spec:
                  width: 100
                  height: 200
                  length : 200
                """;

        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());


        var resp = mvc.perform(MockMvcRequestBuilders.post("/namespaces/test-ns/resources/widget-11/-/annotations")
                        .content(""" 
                                {
                                  "a/key" : "avalue",
                                  "2/key" : "2value"
                                  }
                                """)
                        .contentType("application/json")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        Resource resourceOk = (Resource) resourceRegistry.convertResourceType(fromJson(resp));
        Assertions.assertEquals("2value", resourceOk.getMetadata().getAnnotations().get("2/key"));
    }

    @Test
    public void multiAddLabelSucceeds() throws Exception {
        var resourceContent = """
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-ns
                  name: widget-12
                spec:
                  width: 100
                  height: 200
                  length : 200
                """;

        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());


        var resp = mvc.perform(MockMvcRequestBuilders.post("/namespaces/test-ns/resources/widget-12/-/labels")
                        .content(""" 
                                {
                                  "a/key" : "avalue",
                                  "2/key" : "2value"
                                  }
                                """)
                        .contentType("application/json")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        Resource resourceOk = (Resource) resourceRegistry.convertResourceType(fromJson(resp));
        Assertions.assertEquals("2value", resourceOk.getMetadata().getLabels().get("2/key"));
    }

    @Test
    public void updateIsIdempotent() throws Exception {
        var resourceContent = """
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-ns
                  name: widget-7
                spec:
                  width: 100
                  height: 200
                  length : 200
                """;

        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        var resp = mvc.perform(MockMvcRequestBuilders.post("/resources")
                .content(resourceContent)
                .contentType("application/yaml")
                .header(IAM_PASSPHRASE, "changeit")
                .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        ResourceList resourceList = (ResourceList) resourceRegistry.convertResourceType(fromJson(resp));
        Resource resourceOk = resourceList.getSpec().getItems().getFirst();
        Assertions.assertEquals(1, resourceOk.getMetadata().getAnnotations().get("iac.chthonios.org/revision"));
    }

    @Test
    public void updateWithVersionIsIdempotent() throws Exception {
        var resourceContent = """
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-ns
                  name: widget-8
                  annotations:
                    iac.chthonios.org/version: 1.0
                spec:
                  width: 100
                  height: 200
                  length : 200
                """;

        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        var resp = mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        ResourceList resourceList = (ResourceList) resourceRegistry.convertResourceType(fromJson(resp));
        Resource resourceOk = resourceList.getSpec().getItems().getFirst();
        Assertions.assertEquals(1, resourceOk.getMetadata().getAnnotations().get("iac.chthonios.org/revision"));
    }

    @Test
    public void updateIsNotIdempotent() throws Exception {
        var resourceContent = """
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-ns
                  name: widget-9
                spec:
                  width: 100
                  height: 200
                  length : 200
                """;

        var resourceContent2 = """
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-ns
                  name: widget-9
                spec:
                  width: 100
                  height: 200
                  length : 201
                """;

        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        var resp = mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(resourceContent2)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        ResourceList resourceList = (ResourceList) resourceRegistry.convertResourceType(fromJson(resp));
        Resource resourceOk = resourceList.getSpec().getItems().getFirst();
        Assertions.assertEquals(2, resourceOk.getMetadata().getAnnotations().get("iac.chthonios.org/revision"));
    }

}
