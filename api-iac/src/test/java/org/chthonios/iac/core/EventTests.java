package org.chthonios.iac.core;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLFactory;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.iac.AbstractIacServiceTest;
import org.chthonios.iac.conf.ResourceLoader;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.ResourceList;
import org.chthonios.iac.service.ResourceRegistry;
import org.chthonios.iac.service.ResourceService;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import static org.chthonios.core.bus.Headers.IAM_PASSPHRASE;
import static org.chthonios.core.conf.Components.IAC_RESOURCE_SERVICE;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.MOCK;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = MOCK)
@AutoConfigureMockMvc
@ActiveProfiles("unit-test")
public class EventTests extends AbstractIacServiceTest {

    private final MockMvc mvc;
    private final ResourceService resourceService;
    private final ResourceRegistry resourceRegistry;

    public EventTests(@Autowired ObjectMapper objectMapper, @Autowired YAMLFactory yamlFactory,
                      @Autowired ResourceLoader resourceLoader, @Autowired MockMvc mvc,
                      @Autowired @Qualifier(IAC_RESOURCE_SERVICE) ResourceService resourceService,
                      @Autowired ResourceRegistry resourceRegistry) {
        super(objectMapper, yamlFactory, resourceLoader);
        this.mvc = mvc;
        this.resourceService = resourceService;
        this.resourceRegistry = resourceRegistry;
    }

    @Test
    public void simplePostEventSucceeds() throws Exception {
        var resourceContent = """
                apiVersion: iac.chthonios.org/v1
                kind: Event
                metadata:
                  namespace: test-ns
                  name: my-event
                spec:
                  type: Normal
                  reason: Power Off
                  note: VM powered off
                  time: 1234
                  action: None
                  summary: This is a test event summary
                  reporter: knative/iac.vm.provisioning.vcoperations
                """;

        mvc.perform(MockMvcRequestBuilders.post("/apply")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());
    }

    @Test
    public void simpleDeleteEventSucceeds() throws Exception {
        var resourceContent = """
                apiVersion: iac.chthonios.org/v1
                kind: Event
                metadata:
                  namespace: test-ns
                  name: widget-4
                spec:
                  type: Normal
                  reason: Power Off
                  note: VM powered off
                  time: 1234
                  action: None
                  summary: This is a test event summary
                  reporter: knative/iac.vm.provisioning.vcoperations
                """;

        mvc.perform(MockMvcRequestBuilders.post("/apply")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        mvc.perform(MockMvcRequestBuilders.delete("/namespaces/test-ns/event/widget-4")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        mvc.perform(MockMvcRequestBuilders.get("/namespaces/test-ns/event/widget-4")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .accept("application/json"))
                .andExpect(status().is4xxClientError())
                .andExpect(content().string("\"No resource found for iac.chthonios.org/v1/Event with name widget-4\""));
    }

    @Test
    public void invalidEventTypeFails() throws Exception {
        var resourceContent = """
                apiVersion: iac.chthonios.org/v1
                kind: Event
                metadata:
                  namespace: test-ns
                  name: my-event-4
                spec:
                  type: Unknown
                  reason: Power Off
                  note: VM powered off
                  time: 1234
                  action: None
                  summary: This is a test event summary
                  reporter: knative/iac.vm.provisioning.vcoperations
                """;

        mvc.perform(MockMvcRequestBuilders.post("/apply")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().is4xxClientError())
                .andExpect(content().string(containsString("not one of the values accepted for Enum class: [Error, Warning, Normal]")));
    }


    @Test
    public void simplePostSubResourceEventSucceeds() throws Exception {
        var resourceContent = """
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-event-ns
                  name: my-widget
                spec:
                  width: 100
                  height: 200
                  length : 200
                """;

        var resourceContent2 = """
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-event-ns
                  name: my-widget-2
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

        var eventContent = """
                apiVersion: iac.chthonios.org/v1
                kind: Event
                metadata:
                  namespace: test-event-ns
                spec:
                  type: Warning
                  reason: Power On
                  note: VM powered on
                  time: 1234
                  action: None
                  summary: This is a test event summary
                  reporter: knative/iac.vm.provisioning.vcoperations
                ---
                apiVersion: iac.chthonios.org/v1
                kind: Event
                metadata:
                  namespace: test-event-ns
                spec:
                  type: Normal
                  reason: Power Off
                  note: VM powered off
                  time: 1234
                  action: None
                  summary: This is a test event summary
                  reporter: knative/iac.vm.provisioning.vcoperations
                """;

        mvc.perform(MockMvcRequestBuilders.post("/namespaces/test-event-ns/resources/my-widget/-/apply")
                        .content(resourceContent2)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        mvc.perform(MockMvcRequestBuilders.post("/namespaces/test-event-ns/resources/my-widget-2/-/apply")
                        .content(eventContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        var result = mvc.perform(MockMvcRequestBuilders.get("/namespaces/test-event-ns/resources/my-widget-2/events")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        var resource = (ResourceList) resourceRegistry.convertResourceTypes(fromJson(result)).getFirst();
        Assertions.assertInstanceOf(Resource.class, resource);
        Assertions.assertEquals("iac.chthonios.org/v1/test-event-ns/Resource/my-widget-2", resource.getSpec().getItems().getFirst().getMetadata().getAnnotations().get("iac.chthonios.org/parent-resource"));
        Assertions.assertEquals("iac.chthonios.org/v1/test-event-ns/Resource/my-widget-2/ancestor,iac.chthonios.org/v1/test-event-ns/Resource/my-widget/ancestor", resource.getSpec().getItems().getFirst().getMetadata().getAnnotations().get("iac.chthonios.org/resource-relations"));
    }

    @Test
    public void simpleMoveAndDeleteResourceWithEventSubResourcesSucceeds ()  throws Exception {

        var resourceContent =
                """
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-move
                  name: my-widget-test-move
                spec:
                  width: 100
                  height: 200
                  length : 200
                """;

        var resourceContent2 =
                """
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-move
                  name: my-widget-test-move-2
                spec:
                  width: 100
                  height: 200
                  length : 200
                """;

        var eventContent = """
                apiVersion: iac.chthonios.org/v1
                kind: Event
                metadata:
                  namespace: test-move
                spec:
                  type: Warning
                  reason: Power On
                  note: VM powered on
                  time: 1234
                  action: None
                  summary: This is a test event summary
                  reporter: knative/iac.vm.provisioning.vcoperations
                ---
                apiVersion: iac.chthonios.org/v1
                kind: Event
                metadata:
                  namespace: test-move
                spec:
                  type: Normal
                  reason: Power Off
                  note: VM powered off
                  time: 1234
                  action: None
                  summary: This is a test event summary
                  reporter: knative/iac.vm.provisioning.vcoperations
                """;

        mvc.perform(MockMvcRequestBuilders.post("/apply")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        ThreadLocalState.headers.get().put(IAM_PASSPHRASE, "changeit");

        mvc.perform(MockMvcRequestBuilders.post("/namespaces/test-move/resources/my-widget-test-move/-/apply")
                        .content(resourceContent2)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        mvc.perform(MockMvcRequestBuilders.post("/namespaces/test-move/resources/my-widget-test-move-2/-/apply")
                        .content(eventContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        var result = mvc.perform(MockMvcRequestBuilders.get("/namespaces/test-move/resources/my-widget-test-move-2/events")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        var resource = (ResourceList) resourceRegistry.convertResourceTypes(fromJson(result)).getFirst();

        Assertions.assertInstanceOf(Resource.class, resource);
        Assertions.assertEquals("iac.chthonios.org/v1/test-move/Resource/my-widget-test-move-2", resource.getSpec().getItems().getFirst().getMetadata().getAnnotations().get("iac.chthonios.org/parent-resource"));

//        resourceService.moveResource("iac.chthonios.org/v1","test-move","Resource","my-widget-test-move-2","moved-widget-2");

        mvc.perform(MockMvcRequestBuilders.post("/namespaces/test-move/resources/my-widget-test-move-2/to/moved-widget-2")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        mvc.perform(MockMvcRequestBuilders.get("/namespaces/test-move/resources/moved-widget-2")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        var movedResult= mvc.perform(MockMvcRequestBuilders.get("/namespaces/test-move/resources/moved-widget-2/events")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        var movedResource = (ResourceList) resourceRegistry.convertResourceTypes(fromJson(movedResult)).getFirst();
        Assertions.assertInstanceOf(Resource.class, movedResource);
        Assertions.assertEquals("iac.chthonios.org/v1/test-move/Resource/moved-widget-2", movedResource.getSpec().getItems().getFirst().getMetadata().getAnnotations().get("iac.chthonios.org/parent-resource"));
        Assertions.assertEquals("iac.chthonios.org/v1/test-move/Resource/moved-widget-2/ancestor,iac.chthonios.org/v1/test-move/Resource/my-widget-test-move/ancestor", movedResource.getSpec().getItems().getFirst().getMetadata().getAnnotations().get("iac.chthonios.org/resource-relations"));

        mvc.perform(MockMvcRequestBuilders.delete("/namespaces/test-move/resources/moved-widget-2")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        var deleteSubResourceResult= mvc.perform(MockMvcRequestBuilders.get("/namespaces/test-move/resources/moved-widget-2/events")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        var deleteSubResources = (ResourceList) resourceRegistry.convertResourceTypes(fromJson(deleteSubResourceResult)).getFirst();

        Assertions.assertEquals(0, deleteSubResources.getMetadata().getCount());
    }


    @Test
    public void simpleGetParentResourceForEventSucceeds() throws Exception {
        var resourceContent = """
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-event-ns
                  name: my-widget-3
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

        var eventContent = """
                apiVersion: iac.chthonios.org/v1
                kind: Event
                metadata:
                  namespace: test-event-ns
                spec:
                  type: Warning
                  reason: Power On
                  note: VM powered on
                  time: 1234
                  action: None
                  summary: This is a test event summary
                  reporter: knative/iac.vm.provisioning.vcoperations
                """;


        mvc.perform(MockMvcRequestBuilders.post("/namespaces/test-event-ns/resources/my-widget-3/-/apply")
                        .content(eventContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        var result = mvc.perform(MockMvcRequestBuilders.get("/namespaces/test-event-ns/resources/my-widget-3/events")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        var resource = (ResourceList) resourceRegistry.convertResourceTypes(fromJson(result)).getFirst();
        String resourceName = resource.getSpec().getItems().getFirst().getMetadata().getName();

        var parentResourceResult = mvc.perform(MockMvcRequestBuilders.get(String.format("/namespaces/test-event-ns/events/%s/-/parent",resourceName))
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var parentResource = (Resource) resourceRegistry.convertResourceTypes(fromJson(parentResourceResult)).getFirst();

        Assertions.assertInstanceOf(Resource.class, parentResource);

        Assertions.assertEquals("my-widget-3", parentResource.getMetadata().getName());
    }
}
