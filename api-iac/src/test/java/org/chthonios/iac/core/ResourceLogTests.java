package org.chthonios.iac.core;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLFactory;
import org.chthonios.iac.AbstractIacServiceTest;
import org.chthonios.iac.conf.ResourceLoader;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.ResourceList;
import org.chthonios.iac.service.ResourceRegistry;
import org.chthonios.iac.service.operator.ResourceLogOperator;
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
public class ResourceLogTests extends AbstractIacServiceTest {

    private final MockMvc mvc;
    private final ResourceLogOperator resourceLogOperator;
    private final ResourceRegistry resourceRegistry;

    public ResourceLogTests(@Autowired ObjectMapper objectMapper, @Autowired YAMLFactory yamlFactory,
                            @Autowired ResourceLoader resourceLoader, @Autowired MockMvc mvc,
                            @Autowired ResourceLogOperator resourceLogOperator,
                            @Autowired ResourceRegistry resourceRegistry) {
        super(objectMapper, yamlFactory, resourceLoader);
        this.mvc = mvc;
        this.resourceLogOperator = resourceLogOperator;
        this.resourceRegistry = resourceRegistry;
    }

//    @Test
    public void simplePurgeDurationsLogsSucceeds() throws Exception {
        var policies = """
                ---
                apiVersion: iac.chthonios.org/v1
                kind: ResourceLogPolicy
                metadata:
                  name: test-policy
                  namespace: test-log
                spec:
                  duration : '30s'
                ---
                apiVersion: iac.chthonios.org/v1
                kind: ResourceLogPolicyBinding
                metadata:
                  name: test-binding
                  namespace: test-log
                spec:
                  rules:
                    - apiGroups: ["iac.chthonios.org"]
                      resources: ["Resource"]
                      verbs: ["create","update","delete"]
                  policyRef:
                    kind: ResourceLogPolicy
                    name: test-policy
                    apiGroup: iac.chthonios.org
                """;

        var resources = """
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-log
                  name: widget
                spec:
                  count: 1
                ---
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-log
                  name: widget
                spec:
                  count: 2
                ---
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-log
                  name: widget
                spec:
                  count: 3
                """;

        mvc.perform(MockMvcRequestBuilders.delete("/namespaces/test-log/rlpbs/test-binding")
                        .content(policies)
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                ;

        resourceRegistry.getResourceLocalCache().clearResourceLogPolicyCaches();

        mvc.perform(MockMvcRequestBuilders.delete("/namespaces/test-log/resources/widget")
                .content(policies)
                .header(IAM_PASSPHRASE, "changeit")
                .accept("application/json"))
        ;

        mvc.perform(MockMvcRequestBuilders.post("/apply")
                        .content(policies)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        mvc.perform(MockMvcRequestBuilders.post("/apply")
                        .content(resources)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        Thread.sleep(5000);

        var resp= mvc.perform(MockMvcRequestBuilders.get("/namespaces/test-log/resources/widget/-/revisions")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        ResourceList resourceList = (ResourceList) resourceRegistry.convertResourceType(fromJson(resp));
        Resource resourceOk = resourceList.getSpec().getItems().getFirst();
        Assertions.assertEquals(3, resourceList.getSpec().getItems().size());
        Assertions.assertEquals(3, resourceOk.getMetadata().getAnnotations().get("iac.chthonios.org/revision"));

        Thread.sleep(35000);
        resourceLogOperator.purgeLogs();

        resp= mvc.perform(MockMvcRequestBuilders.get("/namespaces/test-log/resources/widget/-/revisions")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        resourceList = (ResourceList) resourceRegistry.convertResourceType(fromJson(resp));
        Assertions.assertEquals(0, resourceList.getSpec().getItems().size());

    }

//     @Test
     public void simplePurgeCountLogsSucceeds() throws Exception {

        var policies = """
                ---
                apiVersion: iac.chthonios.org/v1
                kind: ResourceLogPolicy
                metadata:
                  name: test-policy-count
                  namespace: test-log-count
                spec:
                  count : 2
                ---
                apiVersion: iac.chthonios.org/v1
                kind: ResourceLogPolicyBinding
                metadata:
                  name: test-binding-count
                  namespace: test-log-count
                spec:
                  rules:
                    - apiGroups: ["iac.chthonios.org"]
                      resources: ["Resource"]
                      verbs: ["create","update","delete"]
                  policyRef:
                    kind: ResourceLogPolicy
                    name: test-policy-count
                    apiGroup: iac.chthonios.org
                """;

        var resources = """
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-log-count
                  name: widget-count
                spec:
                  count: 1
                ---
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-log-count
                  name: widget-count
                spec:
                  count: 2
                ---
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-log-count
                  name: widget-count
                spec:
                  count: 3
                ---
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-log-count
                  name: widget-count
                spec:
                  count: 4
                """;


        mvc.perform(MockMvcRequestBuilders.delete("/namespaces/test-log-count/rlpbs/test-binding-count")
                .content(policies)
                .header(IAM_PASSPHRASE, "changeit")
                .accept("application/json"))
        ;

        mvc.perform(MockMvcRequestBuilders.delete("/namespaces/test-log-count/resources/widget-count")
                .content(policies)
                .header(IAM_PASSPHRASE, "changeit")
                .accept("application/json"))
        ;

       resourceRegistry.getResourceLocalCache().clearResourceLogPolicyCaches();

       mvc.perform(MockMvcRequestBuilders.post("/apply")
                        .content(policies)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        mvc.perform(MockMvcRequestBuilders.post("/apply")
                        .content(resources)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        Thread.sleep(5000);

        var resp= mvc.perform(MockMvcRequestBuilders.get("/namespaces/test-log-count/resources/widget-count/-/revisions")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        ResourceList resourceList = (ResourceList) resourceRegistry.convertResourceType(fromJson(resp));
        Assertions.assertEquals(2, resourceList.getSpec().getItems().size());
        Resource resourceOk = resourceList.getSpec().getItems().getFirst();
        Assertions.assertEquals(4, resourceOk.getMetadata().getAnnotations().get("iac.chthonios.org/revision"));
    }

//    @Test
    public void globalPurgeCountLogsSucceeds() throws Exception {
        var policies = """
                ---
                apiVersion: iac.chthonios.org/v1
                kind: ResourceLogPolicy
                metadata:
                  namespace: test-log-2
                  name: test-policy
                spec:
                  count : 2
                ---
                apiVersion: iac.chthonios.org/v1
                kind: ResourceLogPolicyBinding
                metadata:
                  namespace: test-log-2
                  name: test-binding
                spec:
                  rules:
                    - apiGroups: ["iac.chthonios.org"]
                      resources: ["Resource"]
                      verbs: ["create","update","delete"]
                  policyRef:
                    kind: ResourceLogPolicy
                    name: test-policy
                    apiGroup: iac.chthonios.org
                """;

        var resources = """
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-log-2
                  name: global-widget
                spec:
                  count: 1
                ---
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-log-2
                  name: global-widget
                spec:
                  count: 2
                ---
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-log-2
                  name: global-widget
                spec:
                  count: 3
                ---
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-log-2
                  name: global-widget
                spec:
                  count: 4
                """;


        mvc.perform(MockMvcRequestBuilders.delete("/namespaces/default/rlpbs/test-binding")
                .content(policies)
                .header(IAM_PASSPHRASE, "changeit")
                .accept("application/json"))
        ;

        mvc.perform(MockMvcRequestBuilders.delete("/namespaces/default/resources/global-widget")
                .content(policies)
                .header(IAM_PASSPHRASE, "changeit")
                .accept("application/json"))
        ;

        resourceRegistry.getResourceLocalCache().clearResourceLogPolicyCaches();

        mvc.perform(MockMvcRequestBuilders.post("/apply")
                        .content(policies)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        mvc.perform(MockMvcRequestBuilders.post("/apply")
                        .content(resources)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        Thread.sleep(5000);

        var resp= mvc.perform(MockMvcRequestBuilders.get("/namespaces/test-log-2/resources/global-widget/-/revisions")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        ResourceList resourceList = (ResourceList) resourceRegistry.convertResourceType(fromJson(resp));
        Assertions.assertEquals(2, resourceList.getSpec().getItems().size());
        Resource resourceOk = resourceList.getSpec().getItems().getFirst();
        Assertions.assertEquals(4, resourceOk.getMetadata().getAnnotations().get("iac.chthonios.org/revision"));

    }

//    @Test
    public void resourceScopeWithoutNamesAppliesPerResource() throws Exception {
        // scope=resource with no resourceNames means "apply retention per individual resource".
        // With count=2, each resource independently retains 2 revisions.
        // This differs from kind-scoped where count=2 would retain 2 across ALL resources of the kind.
        var policies = """
                ---
                apiVersion: iac.chthonios.org/v1
                kind: ResourceLogPolicy
                metadata:
                  name: per-resource-policy
                  namespace: test-per-resource
                spec:
                  count: 2
                ---
                apiVersion: iac.chthonios.org/v1
                kind: ResourceLogPolicyBinding
                metadata:
                  name: per-resource-binding
                  namespace: test-per-resource
                spec:
                  rules:
                    - apiGroups: ["iac.chthonios.org"]
                      resources: ["Resource"]
                      scope: resource
                      verbs: ["create","update","delete"]
                  policyRef:
                    kind: ResourceLogPolicy
                    name: per-resource-policy
                    apiGroup: iac.chthonios.org
                """;

        // 4 revisions of widget-alpha
        var alphaResources = """
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-per-resource
                  name: widget-alpha
                spec:
                  count: 1
                ---
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-per-resource
                  name: widget-alpha
                spec:
                  count: 2
                ---
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-per-resource
                  name: widget-alpha
                spec:
                  count: 3
                ---
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-per-resource
                  name: widget-alpha
                spec:
                  count: 4
                """;

        // 4 revisions of widget-beta
        var betaResources = """
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-per-resource
                  name: widget-beta
                spec:
                  count: 1
                ---
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-per-resource
                  name: widget-beta
                spec:
                  count: 2
                ---
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-per-resource
                  name: widget-beta
                spec:
                  count: 3
                ---
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-per-resource
                  name: widget-beta
                spec:
                  count: 4
                """;

        // Clean up
        mvc.perform(MockMvcRequestBuilders.delete("/namespaces/test-per-resource/rlpbs/per-resource-binding")
                .header(IAM_PASSPHRASE, "changeit").accept("application/json"));
        mvc.perform(MockMvcRequestBuilders.delete("/namespaces/test-per-resource/resources/widget-alpha")
                .header(IAM_PASSPHRASE, "changeit").accept("application/json"));
        mvc.perform(MockMvcRequestBuilders.delete("/namespaces/test-per-resource/resources/widget-beta")
                .header(IAM_PASSPHRASE, "changeit").accept("application/json"));
        resourceRegistry.getResourceLocalCache().clearResourceLogPolicyCaches();

        // Create policy and binding
        mvc.perform(MockMvcRequestBuilders.post("/apply")
                        .content(policies).contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit").accept("application/json"))
                .andExpect(status().isOk());

        // Create alpha and beta revisions
        mvc.perform(MockMvcRequestBuilders.post("/apply")
                        .content(alphaResources).contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit").accept("application/json"))
                .andExpect(status().isOk());

        mvc.perform(MockMvcRequestBuilders.post("/apply")
                        .content(betaResources).contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit").accept("application/json"))
                .andExpect(status().isOk());

        Thread.sleep(5000);

        // Purge — scope=resource means count=2 applies per-resource, not per-kind
        resourceLogOperator.purgeLogs();

        // widget-alpha: should retain 2 revisions (per-resource count=2)
        var resp = mvc.perform(MockMvcRequestBuilders.get("/namespaces/test-per-resource/resources/widget-alpha/-/revisions")
                        .header(IAM_PASSPHRASE, "changeit").accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        ResourceList alphaList = (ResourceList) resourceRegistry.convertResourceType(fromJson(resp));
        Assertions.assertEquals(2, alphaList.getSpec().getItems().size(),
                "scope=resource with count=2 should retain 2 revisions per resource (widget-alpha)");

        // widget-beta: should also retain 2 revisions independently
        resp = mvc.perform(MockMvcRequestBuilders.get("/namespaces/test-per-resource/resources/widget-beta/-/revisions")
                        .header(IAM_PASSPHRASE, "changeit").accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        ResourceList betaList = (ResourceList) resourceRegistry.convertResourceType(fromJson(resp));
        Assertions.assertEquals(2, betaList.getSpec().getItems().size(),
                "scope=resource with count=2 should retain 2 revisions per resource (widget-beta)");
    }

//    @Test
    public void filterUsesResourceScopedPolicyOverKindScoped() throws Exception {
        // Set up: kind-scoped binding with count=2 for all Resources,
        // plus a resource-scoped binding with count=5 for "widget-special".
        var policies = """
                ---
                apiVersion: iac.chthonios.org/v1
                kind: ResourceLogPolicy
                metadata:
                  name: kind-policy-filter
                  namespace: test-filter-scope
                spec:
                  count: 2
                ---
                apiVersion: iac.chthonios.org/v1
                kind: ResourceLogPolicy
                metadata:
                  name: resource-policy-filter
                  namespace: test-filter-scope
                spec:
                  count: 5
                ---
                apiVersion: iac.chthonios.org/v1
                kind: ResourceLogPolicyBinding
                metadata:
                  name: kind-binding-filter
                  namespace: test-filter-scope
                spec:
                  rules:
                    - apiGroups: ["iac.chthonios.org"]
                      resources: ["Resource"]
                      verbs: ["create","update","delete"]
                  policyRef:
                    kind: ResourceLogPolicy
                    name: kind-policy-filter
                    apiGroup: iac.chthonios.org
                ---
                apiVersion: iac.chthonios.org/v1
                kind: ResourceLogPolicyBinding
                metadata:
                  name: resource-binding-filter
                  namespace: test-filter-scope
                spec:
                  rules:
                    - apiGroups: ["iac.chthonios.org"]
                      resources: ["Resource"]
                      scope: resource
                      resourceNames: ["widget-special"]
                      verbs: ["create","update","delete"]
                  policyRef:
                    kind: ResourceLogPolicy
                    name: resource-policy-filter
                    apiGroup: iac.chthonios.org
                """;

        // Create 6 revisions of widget-special — resource-scoped count=5 should retain 5
        var resources = """
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-filter-scope
                  name: widget-special
                spec:
                  count: 1
                ---
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-filter-scope
                  name: widget-special
                spec:
                  count: 2
                ---
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-filter-scope
                  name: widget-special
                spec:
                  count: 3
                ---
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-filter-scope
                  name: widget-special
                spec:
                  count: 4
                ---
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-filter-scope
                  name: widget-special
                spec:
                  count: 5
                ---
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-filter-scope
                  name: widget-special
                spec:
                  count: 6
                """;

        // Create 4 revisions of widget-normal — kind-scoped count=2 should retain 2
        var normalResources = """
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-filter-scope
                  name: widget-normal
                spec:
                  count: 1
                ---
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-filter-scope
                  name: widget-normal
                spec:
                  count: 2
                ---
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-filter-scope
                  name: widget-normal
                spec:
                  count: 3
                ---
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-filter-scope
                  name: widget-normal
                spec:
                  count: 4
                """;

        // Clean up
        mvc.perform(MockMvcRequestBuilders.delete("/namespaces/test-filter-scope/rlpbs/kind-binding-filter")
                .header(IAM_PASSPHRASE, "changeit").accept("application/json"));
        mvc.perform(MockMvcRequestBuilders.delete("/namespaces/test-filter-scope/rlpbs/resource-binding-filter")
                .header(IAM_PASSPHRASE, "changeit").accept("application/json"));
        mvc.perform(MockMvcRequestBuilders.delete("/namespaces/test-filter-scope/resources/widget-special")
                .header(IAM_PASSPHRASE, "changeit").accept("application/json"));
        mvc.perform(MockMvcRequestBuilders.delete("/namespaces/test-filter-scope/resources/widget-normal")
                .header(IAM_PASSPHRASE, "changeit").accept("application/json"));
        resourceRegistry.getResourceLocalCache().clearResourceLogPolicyCaches();

        // Create policies and bindings
        mvc.perform(MockMvcRequestBuilders.post("/apply")
                        .content(policies).contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit").accept("application/json"))
                .andExpect(status().isOk());

        // Create widget-special revisions
        mvc.perform(MockMvcRequestBuilders.post("/apply")
                        .content(resources).contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit").accept("application/json"))
                .andExpect(status().isOk());

        // Create widget-normal revisions
        mvc.perform(MockMvcRequestBuilders.post("/apply")
                        .content(normalResources).contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit").accept("application/json"))
                .andExpect(status().isOk());

        Thread.sleep(5000);

        // Trigger purge — this exercises both filter (at log time) and purge paths
        resourceLogOperator.purgeLogs();

        // widget-special: resource-scoped count=5 should retain 5 of the 6 revisions
        var resp = mvc.perform(MockMvcRequestBuilders.get("/namespaces/test-filter-scope/resources/widget-special/-/revisions")
                        .header(IAM_PASSPHRASE, "changeit").accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        ResourceList specialList = (ResourceList) resourceRegistry.convertResourceType(fromJson(resp));
        Assertions.assertEquals(5, specialList.getSpec().getItems().size(),
                "Resource-scoped count=5 should retain 5 revisions for widget-special");

        // widget-normal: kind-scoped count=2 should retain 2 of the 4 revisions
        resp = mvc.perform(MockMvcRequestBuilders.get("/namespaces/test-filter-scope/resources/widget-normal/-/revisions")
                        .header(IAM_PASSPHRASE, "changeit").accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        ResourceList normalList = (ResourceList) resourceRegistry.convertResourceType(fromJson(resp));
        Assertions.assertEquals(2, normalList.getSpec().getItems().size(),
                "Kind-scoped count=2 should retain 2 revisions for widget-normal");
    }

//    @Test
    public void bindingWithNoScopeFieldBehavesAsKindScoped() throws Exception {
        // A binding with no scope field (null) should behave identically to scope=Kind.
        var policies = """
                ---
                apiVersion: iac.chthonios.org/v1
                kind: ResourceLogPolicy
                metadata:
                  name: test-policy-compat
                  namespace: test-compat
                spec:
                  count: 2
                ---
                apiVersion: iac.chthonios.org/v1
                kind: ResourceLogPolicyBinding
                metadata:
                  name: test-binding-compat
                  namespace: test-compat
                spec:
                  rules:
                    - apiGroups: ["iac.chthonios.org"]
                      resources: ["Resource"]
                      verbs: ["create","update","delete"]
                  policyRef:
                    kind: ResourceLogPolicy
                    name: test-policy-compat
                    apiGroup: iac.chthonios.org
                """;

        var resources = """
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-compat
                  name: widget-compat
                spec:
                  count: 1
                ---
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-compat
                  name: widget-compat
                spec:
                  count: 2
                ---
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-compat
                  name: widget-compat
                spec:
                  count: 3
                ---
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: test-compat
                  name: widget-compat
                spec:
                  count: 4
                """;

        // Clean up
        mvc.perform(MockMvcRequestBuilders.delete("/namespaces/test-compat/rlpbs/test-binding-compat")
                .header(IAM_PASSPHRASE, "changeit").accept("application/json"));
        mvc.perform(MockMvcRequestBuilders.delete("/namespaces/test-compat/resources/widget-compat")
                .header(IAM_PASSPHRASE, "changeit").accept("application/json"));
        resourceRegistry.getResourceLocalCache().clearResourceLogPolicyCaches();

        mvc.perform(MockMvcRequestBuilders.post("/apply")
                        .content(policies).contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit").accept("application/json"))
                .andExpect(status().isOk());

        mvc.perform(MockMvcRequestBuilders.post("/apply")
                        .content(resources).contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit").accept("application/json"))
                .andExpect(status().isOk());

        Thread.sleep(5000);

        var resp = mvc.perform(MockMvcRequestBuilders.get("/namespaces/test-compat/resources/widget-compat/-/revisions")
                        .header(IAM_PASSPHRASE, "changeit").accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        ResourceList resourceList = (ResourceList) resourceRegistry.convertResourceType(fromJson(resp));
        Assertions.assertEquals(2, resourceList.getSpec().getItems().size(),
                "No scope field (null) should behave as kind-scoped: count=2 retains 2 revisions");

        mvc.perform(MockMvcRequestBuilders.delete("/namespaces/test-compat/rlpbs/test-binding-compat")
                .header(IAM_PASSPHRASE, "changeit").accept("application/json"));
    }

    @Test
    public void resourceScopeWithWildcardResourceNamesIsAccepted() throws Exception {
        // scope=resource with resourceNames=["*"] is valid — means per-resource retention for all.
        var policies = """
                ---
                apiVersion: iac.chthonios.org/v1
                kind: ResourceLogPolicy
                metadata:
                  name: test-policy-scope-wc
                  namespace: test-scope-wc
                spec:
                  duration: '7d'
                ---
                apiVersion: iac.chthonios.org/v1
                kind: ResourceLogPolicyBinding
                metadata:
                  name: test-binding-scope-wc
                  namespace: test-scope-wc
                spec:
                  rules:
                    - apiGroups: ["iac.chthonios.org"]
                      resources: ["Resource"]
                      scope: resource
                      resourceNames: ["*"]
                      verbs: ["create","update","delete"]
                  policyRef:
                    kind: ResourceLogPolicy
                    name: test-policy-scope-wc
                    apiGroup: iac.chthonios.org
                """;

        mvc.perform(MockMvcRequestBuilders.delete("/namespaces/test-scope-wc/rlpbs/test-binding-scope-wc")
                .header(IAM_PASSPHRASE, "changeit")
                .accept("application/json"));

        mvc.perform(MockMvcRequestBuilders.post("/apply")
                        .content(policies)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());
    }
}
