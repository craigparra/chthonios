package org.chthonios.iac.core;

import org.chthonios.iac.AbstractIacServiceTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLFactory;

import static org.chthonios.core.bus.Headers.IAM_PASSPHRASE;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("in-memory")
class ListExpansionTests extends AbstractIacServiceTest {
    private final MockMvc mvc;

    ListExpansionTests(@Autowired ObjectMapper mapper, @Autowired YAMLFactory yaml, @Autowired MockMvc mvc) {
        super(mapper, yaml);
        this.mvc = mvc;
    }

    private void apply(String yaml) throws Exception {
        mvc.perform(post("/resources").contentType("application/yaml").content(yaml)
                .header(IAM_PASSPHRASE, "changeit")).andExpect(status().isOk());
    }

    private void team(String namespace, String name, String parent, boolean active) throws Exception {
        apply("""
                apiVersion: expansion.test/v1
                kind: Team
                metadata: {namespace: %s, name: %s}
                spec: {parent: %s, active: %s}
                """.formatted(namespace, name, parent, active));
    }

    @BeforeEach
    void createHierarchy() throws Exception {
        apply("""
                apiVersion: iac.chthonios.org/v1
                kind: CustomResourceDefinition
                metadata: {name: expansion-test-v1-Team}
                spec:
                  apiVersion: expansion.test/v1
                  kind: Team
                  verbs: [create, update, get, list]
                """);
        apply("""
                apiVersion: iac.chthonios.org/v1
                kind: ResourceIndexPolicy
                metadata: {name: expansion-test-v1-Team}
                spec:
                  apiVersion: expansion.test/v1
                  items:
                    - {name: key, column: s0, expression: {lang: groovy, expression: 'body.metadata.name'}}
                    - {name: parentKey, column: s1, expression: {lang: groovy, expression: 'body.spec.parent'}}
                    - {name: active, column: b0, expression: {lang: groovy, expression: 'body.spec.active'}}
                  expansions: [{name: children, from: key, to: parentKey, when: active}]
                """);
        team("teams", "platform", "jvm", true);
        team("teams", "runtime", "platform", true);
        team("teams", "jvm", "runtime", true);
        team("teams", "archive", "platform", false);
        team("teams", "hidden", "archive", true);
        team("other-teams", "external", "runtime", true);
    }

    @Test
    void walksTwoIndexedHopsBeforePaging() throws Exception {
        var request = get("/namespaces/teams/Team")
                .queryParam("apiVersion", "expansion.test/v1").queryParam("where", "key = platform")
                .queryParam("expand", "children").queryParam("depth", "2")
                .queryParam("offset", "1").queryParam("limit", "2")
                .header(IAM_PASSPHRASE, "changeit").accept("application/json");
        mvc.perform(request).andExpect(status().isOk())
                .andExpect(jsonPath("$.metadata.count").value(4))
                .andExpect(jsonPath("$.spec.items.length()").value(2))
                .andExpect(jsonPath("$.spec.items[0].metadata.name").value("jvm"))
                .andExpect(jsonPath("$.spec.items[1].metadata.name").value("platform"));
    }

    @Test
    void kindListCanCrossNamespacesAndStopsAtCyclesAndGuardedSources() throws Exception {
        mvc.perform(get("/kinds/Team").param("apiVersion", "expansion.test/v1").param("w", "key=platform")
                        .param("expand", "children").param("depth", "3")
                        .header(IAM_PASSPHRASE, "changeit").accept("application/json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.spec.items[*].metadata.name",
                        containsInAnyOrder("platform", "runtime", "archive", "jvm", "external")));
    }

    @Test
    void depthZeroReturnsOnlyTheSeed() throws Exception {
        mvc.perform(get("/namespaces/teams/Team").param("where", "key=platform")
                        .param("expand", "children").param("depth", "0")
                        .header(IAM_PASSPHRASE, "changeit").accept("application/json"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.metadata.count").value(1))
                .andExpect(jsonPath("$.spec.items[0].metadata.name").value("platform"));
    }

    @Test
    void anInaccessibleIntermediateCannotLeadToAReadableGrandchild() throws Exception {
        apply("""
                apiVersion: rbac.chthonios.org/v1
                kind: Role
                metadata: {namespace: teams, name: limited-team-reader}
                spec:
                  rules:
                    - apiGroups: [expansion.test]
                      resources: [Team]
                      resourceNames: [platform, jvm]
                      verbs: [list]
                ---
                apiVersion: rbac.chthonios.org/v1
                kind: RoleBinding
                metadata: {namespace: teams, name: limited-team-reader}
                spec:
                  subjects: [{kind: Group, name: 'system:unauthenticated', apiGroup: rbac.chthonios.org}]
                  roleRef: {kind: Role, name: limited-team-reader, apiGroup: rbac.chthonios.org}
                """);
        mvc.perform(get("/kinds/Team").param("apiVersion", "expansion.test/v1").param("w", "key=platform")
                        .param("expand", "children").param("depth", "3").accept("application/json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.metadata.count").value(1))
                .andExpect(jsonPath("$.spec.items[*].metadata.name", contains("platform")));
    }

    @ParameterizedTest
    @CsvSource({"children,-1", "children,4", "children,foo", "unknown,1"})
    void rejectsInvalidExpansionRequests(String relation, String depth) throws Exception {
        mvc.perform(get("/namespaces/teams/Team").param("expand", relation).param("depth", depth)
                        .header(IAM_PASSPHRASE, "changeit"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void expansionIsAReadOperation() throws Exception {
        mvc.perform(delete("/namespaces/teams/Team").param("expand", "children").param("where", "key=platform")
                        .header(IAM_PASSPHRASE, "changeit"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/namespaces/teams/Team/platform").header(IAM_PASSPHRASE, "changeit"))
                .andExpect(status().isOk());
    }

}
