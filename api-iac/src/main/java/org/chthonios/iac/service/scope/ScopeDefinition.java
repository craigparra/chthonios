package org.chthonios.iac.service.scope;

import java.util.*;
import static org.chthonios.iac.service.scope.ScopeTypes.require;

/** A compiled scope: its operation, and the fields whose changes matter. */
record ScopeDefinition(Operation operation, List<Sensitivity> sensitivity) {
    ScopeDefinition {
        Objects.requireNonNull(operation);
        sensitivity = List.copyOf(sensitivity);
    }

    /** How a scope finds its members. */
    sealed interface Operation permits Select, Union, Intersection, Exclusion, Reference {}
    /** Selects the resources that match any rule. */
    record Select(List<Rule> rules) implements Operation {
        Select { rules = List.copyOf(rules); }
    }
    /** Contains the members of any input. */
    record Union(List<Address> inputs) implements Operation {
        Union { inputs = List.copyOf(inputs); }
    }
    /** Contains the members that every input shares. */
    record Intersection(List<Address> inputs) implements Operation {
        Intersection { inputs = List.copyOf(inputs); }
    }
    /** Contains the members of a base scope that are in none of the exclusions. */
    record Exclusion(Address base, List<Address> exclusions) implements Operation {
        Exclusion { exclusions = List.copyOf(exclusions); }
    }
    /** Contains the sources that refer to a member of another scope. */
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
    /** How a reference identifies its target. */
    sealed interface ReferenceEnd permits QualifiedName, IndexedValue {}
    /** Identifies the target by type, namespace and name. */
    record QualifiedName() implements ReferenceEnd {}
    /** Identifies the target by the value of an index. */
    record IndexedValue(String index) implements ReferenceEnd {}

    /** Selects resources of one type in the given namespaces that satisfy every predicate. */
    record Rule(TypeKey type, List<String> namespaces, List<ScopePredicate> predicates) {
        Rule {
            namespaces = namespaces.stream().map(Objects::requireNonNull).map(ScopeTypes::namespace).toList();
            predicates = List.copyOf(predicates);
        }
        /** Returns whether a resource matches this rule. */
        boolean matches(Image image) {
            return type.equals(image.address().type()) && namespaces.contains(image.address().namespace())
                    && predicates.stream().allMatch(p -> p.matches(image));
        }
    }
    /** The fields and indexes of a type whose changes matter to a scope. */
    record Sensitivity(TypeKey type, List<List<String>> paths, List<String> indexes) {
        Sensitivity {
            paths = paths.stream().map(List::copyOf).toList();
            indexes = List.copyOf(indexes);
        }
    }

    /** Returns the rules of a select operation. Fails for any other. */
    List<Rule> rules() {
        require(operation instanceof Select, "Only select has flat rules");
        return ((Select) operation).rules();
    }

    /** Returns whether a resource matches any rule of a select operation. */
    boolean matches(Image image) { return rules().stream().anyMatch(rule -> rule.matches(image)); }
}
