package org.chthonios.iac.core;

import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.AbstractIacServiceTest;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.ResourceSelectors;
import org.chthonios.iac.model.rbac.Role;
import org.chthonios.iac.model.rbac.RoleBinding;
import org.chthonios.iac.service.ResourceRegistry;
import org.chthonios.iac.service.ResourceRepository;
import org.chthonios.iac.service.repository.DatabaseResourceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.TestSocketUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLFactory;

import java.util.List;
import java.util.Set;

import static org.chthonios.core.bus.Headers.IAM_PASSPHRASE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.MOCK;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * A kind defined in two API groups (as Statement is in context.chthonios.org/v1 and rdf.chthonios.org/v1):
 * applying either works, and the cross-namespace lists need an apiVersion to choose between them.
 */
@SpringBootTest(webEnvironment = MOCK)
@AutoConfigureMockMvc
@ActiveProfiles("in-memory")
@DirtiesContext
public class KindInSeveralApiGroupsTests extends AbstractIacServiceTest {

    private static final String ALPHA = "alpha.twins.test/v1";
    private static final String BETA = "beta.twins.test/v1";

    // Other suites use unqualified RBAC names. Keep these CRDs out of their databases.
    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry properties) {
        int ldap = TestSocketUtils.findAvailableTcpPort();
        properties.add("spring.ldap.embedded.port", () -> ldap);
        for (String service : List.of("iam", "iac", "datastore")) {
            properties.add("chthonios.service." + service + ".db.jdbc-url", () ->
                    "jdbc:h2:mem:twins-" + service + ";INIT=CREATE SCHEMA IF NOT EXISTS " + service
                            + "\\;SET SCHEMA " + service);
        }
    }

    private final MockMvc mvc;
    private final ResourceRegistry registry;

    public KindInSeveralApiGroupsTests(@Autowired ObjectMapper objectMapper, @Autowired YAMLFactory yamlFactory, @Autowired MockMvc mvc,
                                         @Autowired ResourceRegistry registry) {
        super(objectMapper, yamlFactory);
        this.mvc = mvc;
        this.registry = registry;
    }

    @Test
    void databaseIsTheOnlyResourceRepository(@Autowired ApplicationContext context) {
        assertEquals(Set.of("resourceRepository"), context.getBeansOfType(ResourceRepository.class).keySet());
        assertSame(context.getBean(DatabaseResourceRepository.class), registry.getResourceRepository());
    }

    @Test
    void rbacExposesRolesAndBindingsOnly() throws Exception {
        var group = registry.getResourceRepository().findApiGroup("rbac.chthonios.org");
        var kinds = group.getSpec().getVersions().getFirst().getResources().stream().map(r -> r.getKind()).toList();
        assertEquals(Set.of("Role", "RoleBinding"), Set.copyOf(kinds));
        for (String kind : List.of("User", "Group")) {
            assertThrows(BadRequestException.class, () -> registry.getController("rbac.chthonios.org/v1", kind));
            assertThrows(BadRequestException.class, () -> registry.getResourceType("rbac.chthonios.org/v1", kind));
        }
    }

    @Test
    void customRolesAndBindingsStayOutOfTypedRbacReads() throws Exception {
        var api = "app.twins.test/v1";
        for (var type : List.of(Role.class, RoleBinding.class)) {
            String kind = type.getSimpleName();
            apply(crd(api).replace("Twin", kind));
            apply(twin(api, "app-twins").replace("Twin", kind));
            var repository = registry.getResourceRepository();
            assertEquals(api, repository.queryResource(api, kind, "app-twins", "twin-1").getApiVersion());
            var builtins = repository.queryKindredResources(type);
            assertFalse(builtins.isEmpty());
            assertTrue(builtins.stream().allMatch(resource -> "rbac.chthonios.org/v1".equals(resource.getApiVersion())));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"Role", "RoleBinding"})
    void builtInKindsAreReservedInTheirOwnApiVersion(String kind) throws Exception {
        mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(crd("rbac.chthonios.org/v1").replace("Twin", kind))
                        .contentType("application/yaml").header(IAM_PASSPHRASE, "changeit"))
                .andExpect(status().isBadRequest());
    }

    @ParameterizedTest
    @ValueSource(strings = {"User", "Group"})
    void onlyRbacSubjectsMayBindCustomResourceRoles(String kind) throws Exception {
        apply("""
                apiVersion: rbac.chthonios.org/v1
                kind: Role
                metadata: {namespace: subject-test, name: reader-%1$s}
                spec:
                  rules: [{apiGroups: [alpha.twins.test], resources: [Twin], verbs: [get]}]
                """.formatted(kind));
        var binding = """
                apiVersion: rbac.chthonios.org/v1
                kind: RoleBinding
                metadata: {namespace: subject-test, name: reader-%1$s}
                spec:
                  subjects: [{apiGroup: alpha.twins.test, kind: %1$s, name: bob}]
                  roleRef: {apiGroup: rbac.chthonios.org, kind: Role, name: reader-%1$s}
                """.formatted(kind);
        mvc.perform(MockMvcRequestBuilders.post("/resources").content(binding)
                        .contentType("application/yaml").header(IAM_PASSPHRASE, "changeit"))
                .andExpect(status().isBadRequest());
        apply(binding.replace("alpha.twins.test", "rbac.chthonios.org").replace("name: bob", "name: partners:Bob"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"User", "Group"})
    void subjectNamesBehaveLikeOrdinaryCustomKinds(String kind) throws Exception {
        var plural = kind.toLowerCase() + "s";
        assertEquals(plural, registry.getCanonicalKind(plural));
        apply(crd(ALPHA).replace("Twin", kind).replace("verbs:", "aliases: [" + plural + "]\n  verbs:"));
        assertEquals(ALPHA, registry.getApiVersion(kind));
        assertEquals(ALPHA, registry.getApiVersion(plural));
        var namespace = "identity-twins";
        apply(twin(ALPHA, namespace).replace("Twin", kind));
        var single = mvc.perform(MockMvcRequestBuilders.get("/kinds/{kind}", plural)
                        .header(IAM_PASSPHRASE, "changeit"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertTrue(single.contains(ALPHA), single);

        apply(crd(BETA).replace("Twin", kind));
        assertEquals(Set.of(ALPHA, BETA), Set.copyOf(registry.getApiVersions(kind)));
        assertThrows(BadRequestException.class, () -> registry.getApiVersion(plural));
        var repository = registry.getResourceRepository();
        assertThrows(BadRequestException.class, () -> repository.queryKindredResources(kind, 0, 10));
        assertThrows(BadRequestException.class, () -> repository.queryKindredResources(kind, ResourceSelectors.emptySet()));
        assertThrows(BadRequestException.class, () -> repository.queryResource("", kind, "identity-twins", "twin-1"));
        assertThrows(BadRequestException.class, () -> repository.storeResource(new Resource(null, kind, null)));
        apply(twin(BETA, namespace).replace("Twin", kind));
        for (var api : Set.of(ALPHA, BETA)) {
            var body = mvc.perform(MockMvcRequestBuilders.get("/namespaces/{ns}/{kind}/twin-1", namespace, kind)
                            .queryParam("apiVersion", api).header(IAM_PASSPHRASE, "changeit"))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            assertTrue(body.contains(api), body);
            var names = repository.queryResourceNames(api, kind, List.of(namespace));
            assertEquals(1, names.size());
            assertEquals("twin-1", names.getFirst().getName());
        }
        var path = "/namespaces/" + namespace + "/" + kind + "/";
        mvc.perform(MockMvcRequestBuilders.post(path + "twin-1/to/moved")
                        .queryParam("apiVersion", ALPHA).header(IAM_PASSPHRASE, "changeit"))
                .andExpect(status().isOk());
        mvc.perform(MockMvcRequestBuilders.delete(path + "moved")
                        .queryParam("apiVersion", ALPHA).header(IAM_PASSPHRASE, "changeit"))
                .andExpect(status().isOk());
        assertTrue(repository.queryResourceNames(ALPHA, kind, List.of(namespace)).isEmpty());
        var remaining = mvc.perform(MockMvcRequestBuilders.get("/kinds/{kind}/twin-1", plural)
                        .queryParam("apiVersion", BETA).header(IAM_PASSPHRASE, "changeit"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertTrue(remaining.contains(BETA), remaining);
        assertFalse(remaining.contains(ALPHA), remaining);
        mvc.perform(MockMvcRequestBuilders.get("/kinds/{kind}", kind).header(IAM_PASSPHRASE, "changeit"))
                .andExpect(status().isBadRequest());
    }

    private void apply(String yaml) throws Exception {
        var response = mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content(yaml)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andReturn().getResponse();
        assertTrue(response.getStatus() == 200, response.getContentAsString());
    }

    private String crd(String apiVersion) {
        return """
                ---
                apiVersion: iac.chthonios.org/v1
                kind: CustomResourceDefinition
                metadata:
                  name: %s-Twin
                spec:
                  apiVersion: '%s'
                  kind: Twin
                  verbs: ['create', 'update', 'delete', 'get', 'list']
                """.formatted(apiVersion.replace(".", "-").replace("/", "-"), apiVersion);
    }

    private String twin(String apiVersion, String namespace) {
        return """
                ---
                apiVersion: %s
                kind: Twin
                metadata:
                  namespace: %s
                  name: twin-1
                spec:
                  colour: blue
                """.formatted(apiVersion, namespace);
    }

    /** A long-form named index policy for Twin in one API version, with one item. */
    private String policy(String apiVersion, String item, String column, String expression) {
        return """
                ---
                apiVersion: iac.chthonios.org/v1
                kind: ResourceIndexPolicy
                metadata:
                  name: %s-Twin
                spec:
                  apiVersion: %s
                  items:
                    - name: %s
                      column: %s
                      expression:
                        lang: groovy
                        expression: "%s"
                """.formatted(apiVersion.replace(".", "-").replace("/", "-"), apiVersion, item, column, expression);
    }

    @BeforeEach
    public void applyTwins() throws Exception {
        apply(crd(ALPHA) + crd(BETA));
        apply(policy(ALPHA, "colour", "s0", "body?.spec?.colour")
                + policy(BETA, "shade", "s1", "body?.spec?.colour?.toUpperCase()"));
        apply(twin(ALPHA, "twins-a") + twin(BETA, "twins-b"));
    }

    private String list(String apiVersion, String where) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.get("/kinds/Twin")
                        .queryParam("apiVersion", apiVersion)
                        .queryParam("w", where)
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    @Test
    public void eachApiVersionIsIndexedByItsOwnPolicy() throws Exception {
        var alpha = list(ALPHA, "colour = blue");
        assertTrue(alpha.contains(ALPHA), alpha);
        assertFalse(alpha.contains(BETA), alpha);

        var beta = list(BETA, "shade = BLUE");
        assertTrue(beta.contains(BETA), beta);
        assertFalse(beta.contains(ALPHA), beta);
    }

    @Test
    public void indexColumnsOfAnotherApiVersionsPolicyAreUnknown() throws Exception {
        mvc.perform(MockMvcRequestBuilders.get("/kinds/Twin")
                        .queryParam("apiVersion", BETA)
                        .queryParam("w", "colour = blue")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isBadRequest());
    }

    @Test
    public void listKindredResourcesWithApiVersionReturnsOnlyThatApiVersion() throws Exception {
        var body = mvc.perform(MockMvcRequestBuilders.get("/kinds/Twin")
                        .queryParam("apiVersion", ALPHA)
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertTrue(body.contains(ALPHA), body);
        assertFalse(body.contains(BETA), body);
    }

    @Test
    public void listKindredResourcesWithNameAndApiVersionReturnsOnlyThatApiVersion() throws Exception {
        var body = mvc.perform(MockMvcRequestBuilders.get("/kinds/Twin/twin-1")
                        .queryParam("apiVersion", BETA)
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertTrue(body.contains(BETA), body);
        assertFalse(body.contains(ALPHA), body);
    }

    @Test
    public void namespacedGetWithApiVersionSucceeds() throws Exception {
        mvc.perform(MockMvcRequestBuilders.get("/namespaces/twins-a/Twin/twin-1")
                        .queryParam("apiVersion", ALPHA)
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isOk());
    }

    /**
     * A Cryptograph, a Role granting {@code get} on Twin in one API group,
     * a RoleBinding of the role to the cryptograph, and a Twin of each API version, all in one namespace.
     */
    private void applyGuardedTwins(String namespace, String apiGroup) throws Exception {
        apply("""
                ---
                apiVersion: iac.chthonios.org/v1
                kind: Cryptograph
                metadata:
                  namespace: %1$s
                  name: twin-reader
                spec:
                  key: 'secret'
                  passphrase: 'not what you expect'
                  salt: 'nobody expects the spanish inquisition'
                  iterations : 10
                ---
                apiVersion: rbac.chthonios.org/v1
                kind: Role
                metadata:
                  namespace: %1$s
                  name: twin-reader
                spec:
                  rules:
                    - apiGroups: ["%2$s"]
                      resources: ["Twin"]
                      verbs: ["get"]
                ---
                apiVersion: rbac.chthonios.org/v1
                kind: RoleBinding
                metadata:
                  namespace: %1$s
                  name: twin-reader
                spec:
                  subjects:
                    - kind: Cryptograph
                      name: twin-reader
                      apiGroup: iac.chthonios.org
                  roleRef:
                    kind: Role
                    name: twin-reader
                    apiGroup: rbac.chthonios.org
                """.formatted(namespace, apiGroup));
        apply(twin(ALPHA, namespace).replace("twin-1", "alpha-twin") + twin(BETA, namespace).replace("twin-1", "beta-twin"));
    }

    private org.springframework.mock.web.MockHttpServletResponse get(String apiVersion, String namespace, String name, String passphrase) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.get("/namespaces/%s/Twin/%s".formatted(namespace, name))
                        .queryParam("apiVersion", apiVersion)
                        .header(IAM_PASSPHRASE, passphrase)
                        .accept("application/json"))
                .andReturn().getResponse();
    }

    private void assertDenied(String apiVersion, String namespace, String name, String passphrase) throws Exception {
        var response = get(apiVersion, namespace, name, passphrase);
        assertTrue(response.getStatus() >= 400, "%s %s should be refused: %s".formatted(apiVersion, name, response.getContentAsString()));
    }

    private void assertAllowed(String apiVersion, String namespace, String name, String passphrase) throws Exception {
        var response = get(apiVersion, namespace, name, passphrase);
        assertTrue(response.getStatus() == 200, "%s %s should be allowed: %s".formatted(apiVersion, name, response.getContentAsString()));
    }

    /**
     * The test setup binds a global {@code super} role to every kind ({@code changeit}), so every Twin needs
     * credentials; the Twin role grants the {@code secret} cryptograph Twins in its own API group only.
     */
    @Test
    public void roleForOneApiGroupGrantsOnlyThatApiGroup() throws Exception {
        applyGuardedTwins("twins-rbac-alpha", "alpha.twins.test");

        assertDenied(ALPHA, "twins-rbac-alpha", "alpha-twin", "");
        assertAllowed(ALPHA, "twins-rbac-alpha", "alpha-twin", "secret");
        assertDenied(BETA, "twins-rbac-alpha", "beta-twin", "secret");
        assertAllowed(BETA, "twins-rbac-alpha", "beta-twin", "changeit");
    }

    @Test
    public void roleForTheOtherApiGroupGrantsOnlyThatApiGroup() throws Exception {
        applyGuardedTwins("twins-rbac-beta", "beta.twins.test");

        assertAllowed(BETA, "twins-rbac-beta", "beta-twin", "secret");
        assertDenied(ALPHA, "twins-rbac-beta", "alpha-twin", "secret");
    }

    @Test
    public void roleForAnApiGroupWithoutTheKindIsRejected() throws Exception {
        var body = mvc.perform(MockMvcRequestBuilders.post("/resources")
                        .content("""
                                apiVersion: rbac.chthonios.org/v1
                                kind: Role
                                metadata:
                                  namespace: twins-rbac-missing
                                  name: twin-reader
                                spec:
                                  rules:
                                    - apiGroups: ["gamma.twins.test"]
                                      resources: ["Twin"]
                                      verbs: ["get"]
                                """)
                        .contentType("application/yaml")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString();
        assertTrue(body.contains("does not exist in apiGroups [gamma.twins.test]"), body);
    }

    @Test
    public void listKindredResourcesWithoutApiVersionIsAmbiguous() throws Exception {
        mvc.perform(MockMvcRequestBuilders.get("/kinds/Twin")
                        .header(IAM_PASSPHRASE, "changeit")
                        .accept("application/json"))
                .andExpect(status().isBadRequest());
    }
}
