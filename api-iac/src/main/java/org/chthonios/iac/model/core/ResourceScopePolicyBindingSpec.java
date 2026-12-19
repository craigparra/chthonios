package org.chthonios.iac.model.core;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.chthonios.iac.model.core.ResourceScopeSpec.Ref;
import org.chthonios.iac.model.core.ResourceScopeSpec.Type;
import tools.jackson.databind.JsonNode;
import java.util.List;

/** Applies a scope policy to the changes that its rules match. */
public record ResourceScopePolicyBindingSpec(Ref policy, List<Rule> rules) {
    /** Matches a change by verb, target, namespace, name and the resource's state before and after. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Rule(String verb, Type target, String namespace, String name, State before, State after) {}
    /** Requires a resource to be present or absent, and its fields to match. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record State(String presence, List<Field> fields) {}
    /** Compares one field of a resource with typed operands. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Field(List<String> path, String scalar, String operator, List<JsonNode> operands) {}
}
