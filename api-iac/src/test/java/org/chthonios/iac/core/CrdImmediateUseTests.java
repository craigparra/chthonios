package org.chthonios.iac.core;

import org.chthonios.iac.AbstractIacServiceTest;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLFactory;

import static org.chthonios.core.bus.Headers.IAM_PASSPHRASE;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * A client that uses a CustomResourceDefinition and its index policy as soon as it has created them.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("in-memory")
class CrdImmediateUseTests extends AbstractIacServiceTest {

    private final MockMvc mvc;

    CrdImmediateUseTests(@Autowired ObjectMapper mapper, @Autowired YAMLFactory yaml, @Autowired MockMvc mvc) {
        super(mapper, yaml);
        this.mvc = mvc;
    }

    private void apply(String yaml) throws Exception {
        mvc.perform(post("/resources").contentType("application/yaml").content(yaml)
                .header(IAM_PASSPHRASE, "changeit")).andExpect(status().isOk());
    }

    @RepeatedTest(20)
    void aNewKindCanBeCreatedAndQueriedByIndexStraightAway(RepetitionInfo repetition) throws Exception {
        var kind = "Immediate" + repetition.getCurrentRepetition();
        apply("""
                apiVersion: iac.chthonios.org/v1
                kind: CustomResourceDefinition
                metadata: {name: immediate-test-v1-%1$s}
                spec: {apiVersion: immediate.test/v1, kind: %1$s, verbs: [create, update, get, list]}
                """.formatted(kind));
        apply("""
                apiVersion: iac.chthonios.org/v1
                kind: ResourceIndexPolicy
                metadata: {name: immediate-test-v1-%s}
                spec:
                  apiVersion: immediate.test/v1
                  items: [{name: colour, column: s0, expression: {lang: groovy, expression: 'body.spec.colour'}}]
                """.formatted(kind));
        apply("""
                apiVersion: immediate.test/v1
                kind: %s
                metadata: {namespace: immediate, name: one}
                spec: {colour: blue}
                """.formatted(kind));
        mvc.perform(get("/kinds/" + kind).param("apiVersion", "immediate.test/v1").param("w", "colour = blue")
                        .header(IAM_PASSPHRASE, "changeit").accept("application/json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.metadata.count").value(1));
    }
}
