package org.chthonios.iac.service.scope;

import java.util.List;
import static org.chthonios.iac.service.scope.ScopeTypes.require;

/** The scopes that a policy requires a change to have observed. */
record ScopePolicy(List<Address> required) {
    ScopePolicy {
        required = List.copyOf(required);
        require(!required.isEmpty(), "Expected required scopes");
    }

    /** Applies a policy to the changes that its rules match. */
    record Binding(Address policy, List<PolicyRule> rules) {
        Binding {
            rules = List.copyOf(rules);
            require(!rules.isEmpty(), "Expected policy rules");
        }
    }
}
