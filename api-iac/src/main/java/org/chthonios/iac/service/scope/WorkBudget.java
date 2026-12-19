package org.chthonios.iac.service.scope;

import java.util.List;
import static org.chthonios.iac.service.scope.ScopeDefinition.*;

/** Shared across all images, searches and propagation within one logical operation. */
final class WorkBudget {
    private int remaining;

    WorkBudget(int limit) { remaining = limit; }

    /** Takes work from the budget. Throws when not enough is left. */
    void charge(long amount) {
        if (amount > remaining) throw new CandidateIndex.Overflow();
        remaining -= (int) amount;
    }

    /** Returns a row limit that is one more than the budget, so that reading too much is detected. */
    long probe() { return remaining + 1L; }

    /** Returns whether a resource matches any rule, charging the work of each comparison. */
    boolean matches(List<Rule> rules, Image image) {
        for (var rule : rules) {
            charge(1L + rule.namespaces().size());
            for (var p : rule.predicates()) charge(1L + p.operands().size());
            if (rule.matches(image)) return true;
        }
        return false;
    }

    /** Charges the work of comparing the fields that a scope is sensitive to. */
    void sensitivity(ScopeDefinition definition) {
        for (var field : definition.sensitivity()) {
            charge(1L + field.indexes().size());
            for (var path : field.paths()) charge(1L + path.size());
        }
    }
}
