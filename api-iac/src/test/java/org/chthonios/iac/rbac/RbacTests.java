package org.chthonios.iac.rbac;

import org.chthonios.iac.AbstractIacServiceTest;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.ResourceList;
import org.chthonios.iac.service.ResourceRegistry;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLFactory;

import java.util.Base64;

import static org.chthonios.core.bus.Headers.IAM_PASSPHRASE;
import static org.chthonios.core.bus.Headers.IAM_TOKEN;
import static org.hamcrest.Matchers.contains;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.MOCK;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Exercises role and binding changes through the IAC HTTP API.
 *
 * @since 1.0.0
 */
@SpringBootTest(webEnvironment = MOCK)
@AutoConfigureMockMvc
@ActiveProfiles("in-memory")
public class RbacTests extends AbstractIacServiceTest {

    private final MockMvc mvc;
    private final ResourceRegistry resourceRegistry;

    public RbacTests(@Autowired ObjectMapper objectMapper, @Autowired YAMLFactory yamlFactory, @Autowired MockMvc mvc,
                     @Autowired ResourceRegistry resourceRegistry) {
        super(objectMapper, yamlFactory);
        this.mvc = mvc;
        this.resourceRegistry = resourceRegistry;
    }

    @ParameterizedTest
    @CsvSource({"annotations,true", "annotations,false", "labels,true", "labels,false"})
    void metadataPreviewsRequireTheUpdateBinding(String field, boolean global) throws Exception {
        String namespace = "rbac-preview-" + field + "-" + global;
        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content("""
                                apiVersion: iac.chthonios.org/v1
                                kind: Resource
                                metadata: {namespace: %s, name: widget}
                                spec: {width: 100}
                                """.formatted(namespace))
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit"))
                .andExpect(status().isOk());

        // The reader binding allows get. The super binding requires a passphrase or DG-Super for update.
        String path = global ? "/namespaces/default/namespaces/" + namespace
                : "/namespaces/" + namespace + "/resources/widget";
        String reader = token("space cadet", "spacecadetspassword", iacAudience);
        mvc.perform(MockMvcRequestBuilders.get(path).header(IAM_TOKEN, reader))
                .andExpect(status().isOk());
        for (boolean dryRun : new boolean[]{false, true}) {
            mvc.perform(MockMvcRequestBuilders.post(path + "/-/" + field)
                            .queryParam("dryRun", Boolean.toString(dryRun))
                            .contentType("application/json")
                            .content("{\"stage\":\"preview\"}")
                            .header(IAM_TOKEN, reader))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    void listMetadataLeavesOutWithheldResources() throws Exception {
        // Anonymous callers may list the tally "shown" and no other. The kind is this test's own: another
        // API group with the same kind, in a class that shares this context, would make /kinds/Tally ambiguous.
        for (String yaml : new String[]{"""
                apiVersion: iac.chthonios.org/v1
                kind: CustomResourceDefinition
                metadata: {name: Tally}
                spec:
                  apiVersion: count.test/v1
                  kind: Tally
                  verbs: [create, update, get, list]
                """, """
                apiVersion: count.test/v1
                kind: Tally
                metadata: {namespace: count-test, name: shown}
                spec: {}
                ---
                apiVersion: count.test/v1
                kind: Tally
                metadata: {namespace: count-test, name: withheld}
                spec: {}
                ---
                apiVersion: rbac.chthonios.org/v1
                kind: Role
                metadata: {namespace: count-test, name: tally-reader}
                spec:
                  rules:
                    - {apiGroups: [count.test], resources: [Tally], resourceNames: [shown], verbs: [list]}
                ---
                apiVersion: rbac.chthonios.org/v1
                kind: RoleBinding
                metadata: {namespace: count-test, name: tally-reader}
                spec:
                  subjects: [{kind: Group, name: 'system:unauthenticated', apiGroup: rbac.chthonios.org}]
                  roleRef: {kind: Role, name: tally-reader, apiGroup: rbac.chthonios.org}
                """}) {
            mvc.perform(MockMvcRequestBuilders.post("/resources").content(yaml).contentType("application/yaml")
                    .header(IAM_PASSPHRASE, "changeit")).andExpect(status().isOk());
        }

        mvc.perform(MockMvcRequestBuilders.get("/kinds/Tally").header(IAM_PASSPHRASE, "changeit"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.metadata.count").value(2))
                .andExpect(jsonPath("$.metadata.size").value(2));
        mvc.perform(MockMvcRequestBuilders.get("/kinds/Tally"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.spec.items[*].metadata.name", contains("shown")))
                .andExpect(jsonPath("$.metadata.count").value(1))
                .andExpect(jsonPath("$.metadata.size").value(1))
                .andExpect(jsonPath("$.metadata.continue").value(false));
        // A page that loses a resource must still say that another page follows.
        mvc.perform(MockMvcRequestBuilders.get("/kinds/Tally").queryParam("limit", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.metadata.continue").value(true));
    }

    @Test
    public void simplePostRoleSucceeds() throws Exception {
        var resourceContent = """
                apiVersion: rbac.chthonios.org/v1
                kind: Role
                metadata:
                  namespace: rbac-test
                  name: route-writer
                spec:
                  rules:
                    - apiGroups: ["iac.chthonios.org"]
                      resources: ["Route"]
                      verbs: ["create", "update"]
                """;

        var result = mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        var resource = resourceRegistry.convertResourceTypes(fromJson(result));
        Assertions.assertNotNull(resource);
    }

    @Test
    public void simplePostRoleFailsOnUnknownKind() throws Exception {
        var resourceContent = """
                apiVersion: rbac.chthonios.org/v1
                kind: Role
                metadata:
                  namespace: rbac-test
                  name: route-writer-3
                spec:
                  rules:
                    - apiGroups: ["iac.chthonios.org"]
                      resources: ["Unkind"]
                      verbs: ["create", "update"]
                """;

        var result = mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().is4xxClientError()).andReturn().getResponse().getContentAsString();

        Assertions.assertEquals("\"Role route-writer-3.rbac-test failed: attempting to reference kind Unkind that does not exist in apiGroups [iac.chthonios.org].\"", result);
    }

    @Test
    public void simplePostRoleFailsOnUnknownVerb() throws Exception {
        var resourceContent = """
                apiVersion: rbac.chthonios.org/v1
                kind: Role
                metadata:
                  namespace: rbac-test
                  name: route-writer-3
                spec:
                  rules:
                    - apiGroups: ["iac.chthonios.org"]
                      resources: ["Route"]
                      verbs: ["create", "unverb"]
                """;

        var result = mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().is4xxClientError()).andReturn().getResponse().getContentAsString();

        Assertions.assertEquals("\"Role route-writer-3.rbac-test failed: Unverb not supported for iac.chthonios.org/v1/Route.\"", result);
    }

    @Test
    public void simpleDeleteRoleFailsWhenBound() throws Exception {
        var resourceContent = """
                apiVersion: rbac.chthonios.org/v1
                kind: Role
                metadata:
                  namespace: rbac-test
                  name: route-writer-4
                spec:
                  rules:
                    - apiGroups: ["iac.chthonios.org"]
                      resources: ["Route"]
                      verbs: ["create", "delete"]
                ---
                apiVersion: rbac.chthonios.org/v1
                kind: RoleBinding
                metadata:
                  namespace: rbac-test
                  name: route-writer-4
                spec:
                  subjects:
                    - kind: Group
                      name: DG-Developers
                      apiGroup: rbac.chthonios.org
                  roleRef:
                    kind: Role
                    name: route-writer-4
                    apiGroup: rbac.chthonios.org
                """;

        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        var result = mvc.perform(MockMvcRequestBuilders.delete("/namespaces/rbac-test/roles/route-writer-4")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().is4xxClientError()).andReturn().getResponse().getContentAsString();

        Assertions.assertEquals("\"Role route-writer-4.rbac-test deletion failed: at least one RoleBinding reference exists.\"", result);
    }

    @Test
    public void cryptographBinding() throws Exception {
        var resourceContent = """
                apiVersion: iac.chthonios.org/v1
                kind: Cryptograph
                metadata:
                  namespace: rbac-cryptograph-test
                  name: my-cryptograph
                spec:
                  key: 'secret'
                  passphrase: 'not what you expect'
                  salt: 'nobody expects the spanish inquisition'
                  iterations : 10
                ---
                apiVersion: rbac.chthonios.org/v1
                kind: Role
                metadata:
                  namespace: rbac-cryptograph-test
                  name: route-writer
                spec:
                  rules:
                    - apiGroups: ["iac.chthonios.org"]
                      resources: ["Route"]
                      verbs: ["create", "delete"]
                ---
                apiVersion: rbac.chthonios.org/v1
                kind: RoleBinding
                metadata:
                  namespace: rbac-cryptograph-test
                  name: route-writer
                spec:
                  subjects:
                    - kind: Cryptograph
                      name: my-cryptograph
                      apiGroup: iac.chthonios.org
                  roleRef:
                    kind: Role
                    name: route-writer
                    apiGroup: rbac.chthonios.org
                """;

        var route = """
                apiVersion: iac.chthonios.org/v1
                kind: Route
                metadata:
                  namespace: rbac-cryptograph-test
                  name: my-route
                spec:
                  id: "my-route-id"
                  dsl : yaml
                  definition:
                    - from:
                        uri: "direct:m rbac-cryptograph-test-my-route-123"
                        id: ' rbac-cryptograph-test-my-route-id'
                        steps:
                          - to:
                              uri: "log:test-ns/my-route?level=INFO"
                """;

        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        var resultErr = mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(route)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "")
                        .accept("application/json"))
                .andExpect(status().is4xxClientError()).andReturn().getResponse().getContentAsString();

        var resultOk = mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(route)
                        .contentType("application/yaml")
                        .accept("application/json")
                        .header(IAM_PASSPHRASE, "secret"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        Assertions.assertEquals("\"No credentials provided.\"", resultErr);

        Resource resourceList = resourceRegistry.convertResourceTypes(fromJson(resultOk)).get(0);
        Resource resourceOk = ((ResourceList)(resourceList)).getSpec().getItems().getFirst();
        Assertions.assertEquals("my-cryptograph.rbac-cryptograph-test", resourceOk.getMetadata().getAnnotations().get("iac.chthonios.org/created-by"));
    }

//    @Test
    public void simpleUserAndGroupTest() throws Exception {
        var resourceContent = """
                apiVersion: rbac.chthonios.org/v1
                kind: Role
                metadata:
                  namespace: rbac-test-5
                  name: route-writer-5
                spec:
                  rules:
                    - apiGroups: ["iac.chthonios.org"]
                      resources: ["Route"]
                      verbs: ["create", "delete"]
                ---
                apiVersion: rbac.chthonios.org/v1
                kind: RoleBinding
                metadata:
                  namespace: rbac-test-5
                  name: route-writer-5
                spec:
                  subjects:
                    - kind: User
                      name: bob
                      apiGroup: rbac.chthonios.org
                    - kind: Group
                      name: DG-Developers
                      apiGroup: rbac.chthonios.org
                  roleRef:
                    kind: Role
                    name: route-writer-5
                    apiGroup: rbac.chthonios.org
                
                """;

        var route = """
                apiVersion: iac.chthonios.org/v1
                kind: Route
                metadata:
                  namespace: rbac-test-5
                  name: my-route
                spec:
                  id: "my-route-id"
                  dsl : yaml
                  definition:
                    - from:
                        uri: "direct:my-route-123"
                        id: 'my-route-id'
                        steps:
                          - to:
                              uri: "log:test-ns/my-route?level=INFO"
                """;

        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        var resultErr = mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(route)
                        .contentType("application/yaml")
                        .accept("application/json"))
                .andExpect(status().is4xxClientError()).andReturn().getResponse().getContentAsString();

        Assertions.assertEquals("\"No credentials provided.\"", resultErr);

        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(route)
                        .contentType("application/yaml")
                        .header(IAM_TOKEN, token("space cadet", "spacecadetspassword", iacAudience))
                        .accept("application/json"))
                .andExpect(status().is4xxClientError());

        var resultOK = mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(route)
                        .contentType("application/yaml")
                        .header("Authorization", "Basic " + Base64.getEncoder().encodeToString("bob:bobspassword".getBytes()))
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();;

        mvc.perform(MockMvcRequestBuilders.delete("/namespaces/rbac-test-5/routes/my-route")
                        .header(IAM_TOKEN, token("ben", "benspassword", iacAudience))
                        .accept("application/json"))
                .andExpect(status().isOk());

        Resource resourceList = resourceRegistry.convertResourceTypes(fromJson(resultOK)).get(0);
        Resource resourceOk = ((ResourceList)(resourceList)).getSpec().getItems().getFirst();
        Assertions.assertEquals("bob", resourceOk.getMetadata().getAnnotations().get("iac.chthonios.org/created-by"));
    }

    @Test
    public void simpleSystemAuthenticatedTest() throws Exception {
        var resourceContent = """
                ---
                apiVersion: rbac.chthonios.org/v1
                kind: Role
                metadata:
                  name: rbac-super
                spec:
                  rules:
                    - apiGroups: ["rbac.chthonios.org"]
                      resources: ["*"]
                      verbs: ["*"]
                ---
                apiVersion: rbac.chthonios.org/v1
                kind: Role
                metadata:
                  name: rbac-writer
                spec:
                  rules:
                    - apiGroups: ["rbac.chthonios.org"]
                      resources: ["*"]
                      verbs: ["create","update","delete","delete-collection" ]
                ---
                apiVersion: rbac.chthonios.org/v1
                kind: Role
                metadata:
                  name: rbac-reader
                spec:
                  rules:
                    - apiGroups: [ "rbac.chthonios.org" ]
                      resources: [ "*" ]
                      verbs: [ "get","list" ]
                ---
                apiVersion: rbac.chthonios.org/v1
                kind: RoleBinding
                metadata:
                  name: rbac-reader
                spec:
                  subjects:
                    - kind: Group
                      name: system:authenticated
                      apiGroup: rbac.chthonios.org
                    - kind: Group
                      name: system:unauthenticated
                      apiGroup: rbac.chthonios.org
                  roleRef:
                    kind: Role
                    name: rbac-reader
                    apiGroup: rbac.chthonios.org        
                """;

        mvc.perform(MockMvcRequestBuilders.get("/namespaces/default/role/rbac-reader")
                        .header(IAM_TOKEN, token("space cadet", "spacecadetspassword", iacAudience))
                        .accept("application/json"))
                .andExpect(status().isOk());

        mvc.perform(MockMvcRequestBuilders.get("/namespaces/default/role/rbac-reader")
                        .accept("application/json"))
                .andExpect(status().isOk());   }

    @Test
    public void roleUpdateInvalidatesXrefCache() throws Exception {
        var setupContent = """
                apiVersion: rbac.chthonios.org/v1
                kind: Role
                metadata:
                  namespace: rbac-cache-test
                  name: route-writer-cache
                spec:
                  rules:
                    - apiGroups: ["iac.chthonios.org"]
                      resources: ["Route"]
                      verbs: ["create"]
                ---
                apiVersion: rbac.chthonios.org/v1
                kind: RoleBinding
                metadata:
                  namespace: rbac-cache-test
                  name: route-writer-cache
                spec:
                  subjects:
                    - kind: User
                      name: bob
                      apiGroup: rbac.chthonios.org
                  roleRef:
                    kind: Role
                    name: route-writer-cache
                    apiGroup: rbac.chthonios.org
                """;

        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(setupContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        var route = """
                apiVersion: iac.chthonios.org/v1
                kind: Route
                metadata:
                  namespace: rbac-cache-test
                  name: my-cache-route
                spec:
                  id: "my-cache-route-id"
                  dsl : yaml
                  definition:
                    - from:
                        uri: "direct:my-cache-route-1"
                        id: 'my-cache-route-id'
                        steps:
                          - to:
                              uri: "log:rbac-cache-test/my-cache-route?level=INFO"
                """;

        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(route)
                        .contentType("application/yaml")
                        .header("Authorization", "Basic " + Base64.getEncoder().encodeToString("bob:bobspassword".getBytes()))
                        .accept("application/json"))
                .andExpect(status().isOk());

        var updatedRole = """
                apiVersion: rbac.chthonios.org/v1
                kind: Role
                metadata:
                  namespace: rbac-cache-test
                  name: route-writer-cache
                spec:
                  rules:
                    - apiGroups: ["iac.chthonios.org"]
                      resources: ["Route"]
                      verbs: ["delete"]
                """;

        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(updatedRole)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(route)
                        .contentType("application/yaml")
                        .header("Authorization", "Basic " + Base64.getEncoder().encodeToString("bob:bobspassword".getBytes()))
                        .accept("application/json"))
                .andExpect(status().is4xxClientError());
    }

    @Test
    public void roleBindingDeleteAndReApplyUpdatesCache() throws Exception {
        var setupContent = """
                apiVersion: rbac.chthonios.org/v1
                kind: Role
                metadata:
                  namespace: rbac-reapply-test
                  name: route-writer-reapply
                spec:
                  rules:
                    - apiGroups: ["iac.chthonios.org"]
                      resources: ["Route"]
                      verbs: ["create"]
                ---
                apiVersion: rbac.chthonios.org/v1
                kind: RoleBinding
                metadata:
                  namespace: rbac-reapply-test
                  name: route-writer-reapply
                spec:
                  subjects:
                    - kind: User
                      name: bob
                      apiGroup: rbac.chthonios.org
                  roleRef:
                    kind: Role
                    name: route-writer-reapply
                    apiGroup: rbac.chthonios.org
                """;

        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(setupContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        var route = """
                apiVersion: iac.chthonios.org/v1
                kind: Route
                metadata:
                  namespace: rbac-reapply-test
                  name: my-reapply-route
                spec:
                  id: "my-reapply-route-id"
                  dsl : yaml
                  definition:
                    - from:
                        uri: "direct:my-reapply-route-1"
                        id: 'my-reapply-route-id'
                        steps:
                          - to:
                              uri: "log:rbac-reapply-test/my-reapply-route?level=INFO"
                """;

        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(route)
                        .contentType("application/yaml")
                        .header("Authorization", "Basic " + Base64.getEncoder().encodeToString("bob:bobspassword".getBytes()))
                        .accept("application/json"))
                .andExpect(status().isOk());

        mvc.perform(MockMvcRequestBuilders.delete("/namespaces/rbac-reapply-test/rolebindings/route-writer-reapply")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(route)
                        .contentType("application/yaml")
                        .header("Authorization", "Basic " + Base64.getEncoder().encodeToString("bob:bobspassword".getBytes()))
                        .accept("application/json"))
                .andExpect(status().is4xxClientError());

        var reapplyBinding = """
                apiVersion: rbac.chthonios.org/v1
                kind: RoleBinding
                metadata:
                  namespace: rbac-reapply-test
                  name: route-writer-reapply
                spec:
                  subjects:
                    - kind: User
                      name: bob
                      apiGroup: rbac.chthonios.org
                  roleRef:
                    kind: Role
                    name: route-writer-reapply
                    apiGroup: rbac.chthonios.org
                """;

        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(reapplyBinding)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        var route2 = """
                apiVersion: iac.chthonios.org/v1
                kind: Route
                metadata:
                  namespace: rbac-reapply-test
                  name: my-reapply-route-2
                spec:
                  id: "my-reapply-route-id-2"
                  dsl : yaml
                  definition:
                    - from:
                        uri: "direct:my-reapply-route-2"
                        id: 'my-reapply-route-id-2'
                        steps:
                          - to:
                              uri: "log:rbac-reapply-test/my-reapply-route-2?level=INFO"
                """;

        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(route2)
                        .contentType("application/yaml")
                        .header("Authorization", "Basic " + Base64.getEncoder().encodeToString("bob:bobspassword".getBytes()))
                        .accept("application/json"))
                .andExpect(status().isOk());
    }

    @Test
    public void hieacrhyUserAndGroupTest() throws Exception {
        var resourceContent = """
                apiVersion: iac.chthonios.org/v1
                kind: Namespace
                metadata:
                  name: rbac-parent
                ---
                apiVersion: iac.chthonios.org/v1
                kind: Namespace
                metadata:
                  name: rbac-child
                  annotations:
                    iac.chthonios.org/parent-resource:  iac.chthonios.org/v1/default/Namespace/rbac-parent
                    iac.chthonios.org/resource-relations:  iac.chthonios.org/v1/default/Namespace/rbac-parent/ancestor
                ---
                apiVersion: rbac.chthonios.org/v1
                kind: Role
                metadata:
                  namespace: rbac-parent
                  name: route-writer
                spec:
                  rules:
                    - apiGroups: ["iac.chthonios.org"]
                      resources: ["Route"]
                      verbs: ["create", "delete"]
                ---
                apiVersion: rbac.chthonios.org/v1
                kind: RoleBinding
                metadata:
                  namespace: rbac-parent
                  name: route-writer
                spec:
                  subjects:
                    - kind: User
                      name: bob
                      apiGroup: rbac.chthonios.org
                    - kind: Group
                      name: DG-Developers
                      apiGroup: rbac.chthonios.org
                  roleRef:
                    kind: Role
                    name: route-writer
                    apiGroup: rbac.chthonios.org
                """;

        var route = """
                apiVersion: iac.chthonios.org/v1
                kind: Route
                metadata:
                  namespace: rbac-child
                  name: my-route
                spec:
                  id: "my-route-id"
                  dsl : yaml
                  definition:
                    - from:
                        uri: "direct:my-route-1234"
                        id: 'my-route-id-child'
                        steps:
                          - to:
                              uri: "log:test-ns/my-route?level=INFO"
                """;

        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        var resultErr = mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(route)
                        .contentType("application/yaml")
                        .accept("application/json"))
                .andExpect(status().is4xxClientError()).andReturn().getResponse().getContentAsString();

        Assertions.assertEquals("\"No credentials provided.\"", resultErr);

        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(route)
                        .contentType("application/yaml")
                        .header(IAM_TOKEN, token("space cadet", "spacecadetspassword", iacAudience))
                        .accept("application/json"))
                .andExpect(status().is4xxClientError());

        var resultOK = mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(route)
                        .contentType("application/yaml")
                        .header("Authorization", "Basic " + Base64.getEncoder().encodeToString("bob:bobspassword".getBytes()))
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();;

    }

    @Test
    public void roleBindingAppliesToGrandchildNamespace() throws Exception {
        var resourceContent = """
                apiVersion: iac.chthonios.org/v1
                kind: Namespace
                metadata:
                  name: rbac-tree
                ---
                apiVersion: iac.chthonios.org/v1
                kind: Namespace
                metadata:
                  name: rbac-tree-mid
                  annotations:
                    iac.chthonios.org/parent-resource:  iac.chthonios.org/v1/default/Namespace/rbac-tree
                ---
                apiVersion: iac.chthonios.org/v1
                kind: Namespace
                metadata:
                  name: rbac-tree-mid-leaf
                  annotations:
                    iac.chthonios.org/parent-resource:  iac.chthonios.org/v1/default/Namespace/rbac-tree-mid
                ---
                apiVersion: rbac.chthonios.org/v1
                kind: Role
                metadata:
                  namespace: rbac-tree
                  name: route-writer
                spec:
                  rules:
                    - apiGroups: ["iac.chthonios.org"]
                      resources: ["Route"]
                      verbs: ["create", "delete"]
                ---
                apiVersion: rbac.chthonios.org/v1
                kind: RoleBinding
                metadata:
                  namespace: rbac-tree
                  name: route-writer
                spec:
                  subjects:
                    - kind: User
                      name: bob
                      apiGroup: rbac.chthonios.org
                  roleRef:
                    kind: Role
                    name: route-writer
                    apiGroup: rbac.chthonios.org
                """;

        var route = """
                apiVersion: iac.chthonios.org/v1
                kind: Route
                metadata:
                  namespace: rbac-tree-mid-leaf
                  name: my-route
                spec:
                  id: "my-route-id-leaf"
                  dsl : yaml
                  definition:
                    - from:
                        uri: "direct:my-route-leaf"
                        id: 'my-route-id-leaf'
                        steps:
                          - to:
                              uri: "log:test-ns/my-route?level=INFO"
                """;

        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(resourceContent)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());

        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(route)
                        .contentType("application/yaml")
                        .header(IAM_TOKEN, token("space cadet", "spacecadetspassword", iacAudience))
                        .accept("application/json"))
                .andExpect(status().is4xxClientError());

        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(route)
                        .contentType("application/yaml")
                        .header(IAM_TOKEN, token("bob", "bobspassword", iacAudience))
                        .accept("application/json"))
                .andExpect(status().isOk());
    }
}
