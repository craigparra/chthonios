package org.chthonios.iac.core;

import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import tools.jackson.databind.ObjectMapper;
import org.chthonios.iac.AbstractIacServiceTest;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.dataformat.yaml.YAMLFactory;

import static org.chthonios.core.bus.Headers.IAM_PASSPHRASE;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
public class KindInSeveralApiGroupsTests extends AbstractIacServiceTest {

    private static final String ALPHA = "alpha.twins.test/v1";
    private static final String BETA = "beta.twins.test/v1";

    private final MockMvc mvc;

    public KindInSeveralApiGroupsTests(@Autowired ObjectMapper objectMapper, @Autowired YAMLFactory yamlFactory, @Autowired MockMvc mvc) {
        super(objectMapper, yamlFactory);
        this.mvc = mvc;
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
