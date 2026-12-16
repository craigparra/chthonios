package org.chthonios.iac.model.core;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.chthonios.iac.model.core.ResourceScopeSpec.Ref;
import org.chthonios.iac.model.core.ResourceScopeSpec.Type;
import tools.jackson.databind.JsonNode;
import java.util.List;

public record ResourceScopePolicyBindingSpec(Ref policy, List<Rule> rules) {
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Rule(String verb, Type target, String namespace, String name, State before, State after) {}
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record State(String presence, List<Field> fields) {}
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Field(List<String> path, String scalar, String operator, List<JsonNode> operands) {}
}
