package org.chthonios.iac.core;

import java.util.List;

import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.model.core.ResourceIndexExpansion;
import org.chthonios.iac.model.core.ResourceIndexPolicySpec;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;

class ResourceIndexExpansionTests {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void readsAndWritesHierarchyAndLegacyPolicies() throws Exception {
        var policy = mapper.readValue("""
                {"items":[{"name":"key","column":"s0"},{"name":"parent","column":"s1"}],
                 "expansions":[{"name":"children","from":"key","to":"parent"}]}
                """, ResourceIndexPolicySpec.class);
        policy.validateExpansions();
        var restored = mapper.readValue(mapper.writeValueAsString(policy), ResourceIndexPolicySpec.class);
        assertEquals(List.of(new ResourceIndexExpansion("children", "key", "parent", null)), restored.getExpansions());
        mapper.readValue("{}", ResourceIndexPolicySpec.class).validateExpansions();
    }

    @Test
    void validatesGuardAndBothEndsOfStatementRelations() throws Exception {
        var policy = mapper.readValue("""
                {"items":[{"name":"subject","column":"s0"},{"name":"object","column":"s2"},
                          {"name":"boundedObject","column":"b2"}]}
                """, ResourceIndexPolicySpec.class);
        var outgoing = new ResourceIndexExpansion("outgoing", "object", "subject", "boundedObject");
        policy.setExpansions(List.of(outgoing));
        policy.validateExpansions();
        for (var invalid : List.of(
                new ResourceIndexExpansion("unknown", "object", "missing", null),
                new ResourceIndexExpansion("mismatch", "object", "boundedObject", null),
                new ResourceIndexExpansion("badGuard", "object", "subject", "object"),
                outgoing)) {
            policy.setExpansions(List.of(outgoing, invalid));
            assertThrows(BadRequestException.class, policy::validateExpansions);
        }
    }
}
