package org.chthonios.iac.service.scope;

import org.chthonios.iac.service.ResourceRegistry;
import java.util.*;
import static org.chthonios.iac.service.scope.ScopeDefinition.*;
import static org.chthonios.iac.service.scope.ScopePredicate.*;
import static org.chthonios.iac.service.scope.ScopeTypes.*;

/** Checks scope definitions and puts them in canonical form. */
final class ScopeCompiler {
    private static final TypeKey SCOPE = new TypeKey("iac.chthonios.org/v1", "ResourceScope");
    private final ResourceRegistry registry;
    // Trusted snapshot of available qualified types and their logical index types.
    private final Map<TypeKey, Map<String, Scalar>> schema;

    ScopeCompiler(ResourceRegistry registry, Map<TypeKey, Map<String, Scalar>> schema) {
        this.registry = registry;
        var snapshot = new HashMap<TypeKey, Map<String, Scalar>>();
        schema.forEach((type, fields) -> snapshot.put(type, Map.copyOf(fields)));
        this.schema = Map.copyOf(snapshot);
    }

    /** Returns the canonical form of a definition. Refuses one that is incomplete or not permitted. */
    ScopeDefinition compile(ScopeDefinition input) throws Exception {
        Operation operation = switch (input.operation()) {
            case Select select -> {
                require(!select.rules().isEmpty(), "Select requires rules");
                var rules = new ArrayList<Rule>();
                for (var rule : select.rules()) rules.add(rule(rule));
                yield new Select(rules);
            }
            case Union union -> new Union(inputs(union.inputs(), 2));
            case Intersection intersection -> new Intersection(inputs(intersection.inputs(), 2));
            case Exclusion exclusion -> {
                var base = scope(exclusion.base());
                var exclusions = inputs(exclusion.exclusions(), 1);
                require(!exclusions.contains(base), "Base also excluded");
                yield new Exclusion(base, exclusions);
            }
            case Reference reference -> reference(reference);
        };

        var sensitivities = new ArrayList<Sensitivity>();
        var types = new HashSet<TypeKey>();
        for (var sensitivity : input.sensitivity()) {
            var type = type(sensitivity.type());
            require(types.add(type), "Duplicate sensitivity for type");
            var paths = sensitivity.paths();
            var indexes = sensitivity.indexes();
            require(!paths.isEmpty() || !indexes.isEmpty(), "Empty sensitivity");
            distinct(paths);
            distinct(indexes);
            for (var path : paths) {
                require(!path.isEmpty() && path.stream().noneMatch(String::isEmpty), "Empty path");
            }
            indexes.forEach(key -> field(type, key));
            sensitivities.add(new Sensitivity(type, paths, indexes));
        }
        return new ScopeDefinition(operation, sensitivities);
    }

    private Reference reference(Reference reference) throws Exception {
        var source = rule(reference.source());
        var sourceType = field(source.type(), reference.sourceIndex());
        var targetType = type(reference.targetType());
        require(reference.targetNamespace() != null, "Reference requires explicit target namespace");
        switch (reference.end()) {
            case QualifiedName ignored -> require(sourceType == Scalar.STRING, "Expected indexed name");
            case IndexedValue target -> require(field(targetType, target.index()) == sourceType, "Incompatible join");
        }
        return new Reference(source, reference.sourceIndex(), scope(reference.targetScope()), targetType,
                reference.targetNamespace(), reference.end(), sourceType);
    }

    private Rule rule(Rule rule) throws Exception {
        var type = type(rule.type());
        require(!rule.namespaces().isEmpty(), "Rule requires explicit namespace targets");
        var namespaces = rule.namespaces();
        distinct(namespaces);
        for (var predicate : rule.predicates()) {
            if (predicate.source() == Source.INDEX) {
                require(field(type, predicate.key()) == predicate.scalar(), "Incompatible index declaration");
            }
        }
        return new Rule(type, namespaces, rule.predicates());
    }

    private Scalar field(TypeKey type, String key) {
        var scalar = schema.get(type).get(key);
        require(scalar != null && scalar != Scalar.NULL, "Unknown or untyped index: " + key);
        return scalar;
    }

    private List<Address> inputs(List<Address> inputs, int minimum) throws Exception {
        require(inputs.size() >= minimum, "Too few scope inputs");
        var result = new ArrayList<Address>();
        for (var input : inputs) result.add(scope(input));
        distinct(result);
        return result;
    }

    private Address scope(Address input) throws Exception {
        require(canonical(input.type()).equals(SCOPE), "Expected qualified ResourceScope");
        exact(input.name());
        return new Address(SCOPE, input.namespace(), input.name());
    }

    private TypeKey type(TypeKey input) throws Exception {
        var type = canonical(input);
        require(schema.containsKey(type), "Unknown qualified type");
        return type;
    }

    private TypeKey canonical(TypeKey type) throws Exception {
        exact(type.apiVersion());
        exact(type.kind());
        return new TypeKey(type.apiVersion(), registry.getCanonicalKind(type.kind()));
    }

    private static void distinct(List<?> values) {
        require(new HashSet<>(values).size() == values.size(), "Duplicate input");
    }
}
