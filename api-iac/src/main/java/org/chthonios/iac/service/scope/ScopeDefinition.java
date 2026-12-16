package org.chthonios.iac.service.scope;

import java.util.*;
import static org.chthonios.iac.service.scope.ScopeTypes.require;

record ScopeDefinition(Operation operation, List<Sensitivity> sensitivity) {
    ScopeDefinition {
        Objects.requireNonNull(operation);
        sensitivity = List.copyOf(sensitivity);
    }

    sealed interface Operation permits Select, Union, Intersection, Exclusion, Reference {}
    record Select(List<Rule> rules) implements Operation {
        Select { rules = List.copyOf(rules); }
    }
    record Union(List<Address> inputs) implements Operation {
        Union { inputs = List.copyOf(inputs); }
    }
    record Intersection(List<Address> inputs) implements Operation {
        Intersection { inputs = List.copyOf(inputs); }
    }
    record Exclusion(Address base, List<Address> exclusions) implements Operation {
        Exclusion { exclusions = List.copyOf(exclusions); }
    }
    record Reference(Rule source, String sourceIndex, Address targetScope, TypeKey targetType,
                     String targetNamespace, ReferenceEnd end, ScopePredicate.Scalar scalar) implements Operation {
        Reference {
            if (targetNamespace != null) targetNamespace = ScopeTypes.namespace(targetNamespace);
        }
        Reference(Rule source, String sourceIndex, Address targetScope, TypeKey targetType,
                  String targetNamespace, ReferenceEnd end) {
            this(source, sourceIndex, targetScope, targetType, targetNamespace, end,
                    end instanceof QualifiedName ? ScopePredicate.Scalar.STRING : null);
        }
    }
    sealed interface ReferenceEnd permits QualifiedName, IndexedValue {}
    record QualifiedName() implements ReferenceEnd {}
    record IndexedValue(String index) implements ReferenceEnd {}

    record Rule(TypeKey type, List<String> namespaces, List<ScopePredicate> predicates) {
        Rule {
            namespaces = namespaces.stream().map(Objects::requireNonNull).map(ScopeTypes::namespace).toList();
            predicates = List.copyOf(predicates);
        }
        boolean matches(Image image) {
            return type.equals(image.address().type()) && namespaces.contains(image.address().namespace())
                    && predicates.stream().allMatch(p -> p.matches(image));
        }
    }
    record Sensitivity(TypeKey type, List<List<String>> paths, List<String> indexes) {
        Sensitivity {
            paths = paths.stream().map(List::copyOf).toList();
            indexes = List.copyOf(indexes);
        }
    }

    List<Rule> rules() {
        require(operation instanceof Select, "Only select has flat rules");
        return ((Select) operation).rules();
    }

    boolean matches(Image image) { return rules().stream().anyMatch(rule -> rule.matches(image)); }
}
