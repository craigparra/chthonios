package org.chthonios.iac.service.scope;

import java.util.*;
import tools.jackson.databind.JsonNode;
import static org.chthonios.iac.service.scope.ScopePredicate.*;
import static org.chthonios.iac.service.scope.ScopeTypes.require;

/** Literal path segments. An absent whole state never satisfies a field test. */
record PolicyRule(String verb, TypeKey target, String namespace, String name, State before, State after) {
    enum Presence { ANY, PRESENT, ABSENT }

    record Field(List<String> path, Scalar scalar, Operator operator, List<JsonNode> operands) {
        Field {
            path = List.copyOf(path);
            require(!path.isEmpty() && path.stream().noneMatch(String::isEmpty), "Empty policy field path");
            operands = operands.stream().map(JsonNode::deepCopy).toList();
            ScopePredicate.validate(scalar, operator, operands, true);
        }

        boolean matches(JsonNode value) {
            for (String segment : path) value = value.path(segment);
            return ScopePredicate.test(scalar, operator, operands, value, !value.isMissingNode());
        }
    }

    record State(Presence presence, List<Field> fields) {
        State {
            Objects.requireNonNull(presence);
            fields = List.copyOf(fields);
            require(presence != Presence.ABSENT || fields.isEmpty(), "Absent state cannot specify fields");
        }

        boolean matches(Optional<Image> image) {
            if (image.isEmpty()) return presence != Presence.PRESENT && fields.isEmpty();
            if (presence == Presence.ABSENT) return false;
            if (fields.isEmpty()) return true;
            var body = image.get().body();
            return fields.stream().allMatch(field -> field.matches(body));
        }

        void charge(WorkBudget work) {
            work.charge(1);
            for (var field : fields) work.charge(1L + field.path().size() + field.operands().size());
        }
    }

    void charge(WorkBudget work) {
        before.charge(work);
        after.charge(work);
    }

    boolean matches(Change change) {
        return before.matches(change.before()) && after.matches(change.after());
    }
}
