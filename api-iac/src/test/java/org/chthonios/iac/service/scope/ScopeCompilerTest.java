package org.chthonios.iac.service.scope;

import org.chthonios.iac.service.ResourceRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.chthonios.iac.service.scope.ScopeDefinition.*;
import static org.chthonios.iac.service.scope.ScopePredicate.*;

class ScopeCompilerTest {
    final JsonNodeFactory json = JsonNodeFactory.instance;
    final TypeKey type = new TypeKey("example.org/v1", "Claim");
    final ResourceRegistry registry = mock(ResourceRegistry.class);
    final ScopeCompiler compiler;

    ScopeCompilerTest() throws Exception {
        when(registry.getCanonicalKind("Claim")).thenReturn("Claim");
        when(registry.getCanonicalKind("claims")).thenReturn("Claim");
        compiler = new ScopeCompiler(registry, Map.of(type, Map.of("n", Scalar.NUMBER, "s", Scalar.STRING)));
    }

    Image image(JsonNode n, String s) {
        return new Image("1", new Address(type, "", "sample"), json.objectNode(),
                Map.of("n", n, "s", json.stringNode(s)));
    }

    ScopePredicate number(Operator op, Integer... operands) {
        return new ScopePredicate(Source.INDEX, "n", Scalar.NUMBER, op,
                java.util.Arrays.stream(operands).<JsonNode>map(json::numberNode).toList());
    }

    @Test void typedOperators() {
        var missing = image(json.nullNode(), "");
        var zero = image(json.numberNode(0), "");
        var notIn = number(Operator.NOT_IN, 2);
        var exists = number(Operator.EXISTS);
        assertFalse(notIn.matches(missing));
        assertTrue(exists.matches(zero));
        var stringExists = new ScopePredicate(Source.INDEX, "s", Scalar.STRING, Operator.EXISTS, List.of());
        assertTrue(stringExists.matches(zero));
    }

    @ParameterizedTest
    @CsvSource({"EQUALS,false", "NOT_EQUALS,true", "IN,false", "NOT_IN,true", "EXISTS,true",
            "DOES_NOT_EXIST,false", "GREATER_THAN,true", "GREATER_THAN_OR_EQUAL,true",
            "LESS_THAN,false", "LESS_THAN_OR_EQUAL,false"})
    void operatorTable(Operator op, boolean expected) {
        var predicate = op == Operator.EXISTS || op == Operator.DOES_NOT_EXIST ? number(op) : number(op, 1);
        assertEquals(expected, predicate.matches(image(json.numberNode(2), "")));
    }

    ScopeDefinition compile(Rule... rules) throws Exception {
        return compiler.compile(new ScopeDefinition(new Select(List.of(rules)), List.of()));
    }

    @Test void qualifiedRules() throws Exception {
        var alias = new Rule(new TypeKey(type.apiVersion(), "claims"), List.of("default"), List.of());
        var other = new Rule(type, List.of("billing"), List.of());
        var compiled = compile(alias, other);
        assertEquals(2, compiled.rules().size());
        assertEquals(type, compiled.rules().getFirst().type());
        assertEquals(List.of(""), compiled.rules().getFirst().namespaces());
        assertThrows(IllegalArgumentException.class, () ->
                compile(new Rule(type, List.of("Billing", "billing"), List.of())));
        assertFalse(compiled.matches(new Image("id", new Address(new TypeKey("example.org/V1", "Claim"), "billing", "item"),
                json.objectNode(), Map.of())));
        var wildcardKind = new Rule(new TypeKey(type.apiVersion(), "*"), List.of(""), List.of());
        assertThrows(IllegalArgumentException.class, () -> compile(wildcardKind));
    }

    @Test void flatRules() throws Exception {
        var first = new Rule(type, List.of(""), List.of(number(Operator.EQUALS, 1), number(Operator.EQUALS, 2)));
        var second = new Rule(type, List.of(""), List.of(number(Operator.GREATER_THAN, 1), number(Operator.LESS_THAN, 3)));
        var compiled = compile(first, second);
        assertTrue(compiled.matches(image(json.numberNode(2), "")));
        assertFalse(compiled.matches(image(json.numberNode(1), "")));
    }

    @Test void metadataPresenceUsesLiteralKey() {
        var body = json.objectNode();
        body.putObject("metadata").putObject("annotations").putNull("x.y/z");
        var item = new Image("1", new Address(type, "", "sample"), body, Map.of());
        body.removeAll();
        var exists = new ScopePredicate(Source.ANNOTATION, "x.y/z", Scalar.STRING, Operator.EXISTS, List.of());
        assertTrue(exists.matches(item));
        assertThrows(IllegalArgumentException.class, () -> number(Operator.DOES_NOT_EXIST).matches(item));
        assertThrows(IllegalArgumentException.class, () -> number(Operator.EXISTS).matches(image(json.stringNode("0"), "")));
    }

    @Test void setInputsAndReferences() throws Exception {
        var scopeType = new TypeKey("iac.chthonios.org/v1", "ResourceScope");
        when(registry.getCanonicalKind("ResourceScope")).thenReturn("ResourceScope");
        var base = new Address(scopeType, "default", "base");
        var other = new Address(scopeType, "", "other");
        var source = new Rule(type, List.of("default"), List.of());
        for (Operation valid : List.of(new Union(List.of(base, other)), new Intersection(List.of(base, other)),
                new Exclusion(base, List.of(other)), new Reference(source, "s", base, type, "", new QualifiedName()),
                new Reference(source, "n", base, type, "", new IndexedValue("n")))) {
            assertDoesNotThrow(() -> compiler.compile(new ScopeDefinition(valid, List.of())));
        }
        for (Operation invalid : List.of(new Union(List.of(base, base)), new Intersection(List.of(other)),
                new Exclusion(base, List.of(base)), new Reference(source, "n", base, type, "", new IndexedValue("s")),
                new Reference(source, "s", base, type, null, new QualifiedName()))) {
            assertThrows(IllegalArgumentException.class, () -> compiler.compile(new ScopeDefinition(invalid, List.of())));
        }
    }

    @Test void sensitivityAndOperandValidation() {
        var select = new Select(List.of(new Rule(type, List.of(""), List.of())));
        var sensitivity = new Sensitivity(type, List.of(List.of("spec", "value")), List.of("s"));
        var alias = new Sensitivity(new TypeKey(type.apiVersion(), "claims"), sensitivity.paths(), List.of());
        assertDoesNotThrow(() -> compiler.compile(new ScopeDefinition(select, List.of(sensitivity))));
        for (var invalid : List.of(List.of(sensitivity, alias), List.of(new Sensitivity(type, List.of(), List.of())),
                List.of(new Sensitivity(type, List.of(), List.of("undeclared"))))) {
            assertThrows(IllegalArgumentException.class, () -> compiler.compile(new ScopeDefinition(select, invalid)));
        }
        assertThrows(IllegalArgumentException.class, () -> number(Operator.IN));
        assertThrows(IllegalArgumentException.class, () -> new ScopePredicate(Source.LABEL, "n",
                Scalar.NUMBER, Operator.LESS_THAN, List.of(json.numberNode(1))));
        assertThrows(IllegalArgumentException.class, () -> new ScopePredicate(Source.INDEX, "n",
                Scalar.NUMBER, Operator.IN, List.of(json.stringNode("1"))));
    }

    @ParameterizedTest
    @CsvSource({"GREATER_THAN,false", "GREATER_THAN_OR_EQUAL,true", "LESS_THAN,false", "LESS_THAN_OR_EQUAL,true"})
    void equalOrderedOperands(Operator operator, boolean expected) {
        assertEquals(expected, number(operator, 2).matches(image(json.numberNode(2), "")));
    }

    @ParameterizedTest
    @CsvSource({"NOT_EQUALS,object", "NOT_IN,object", "NOT_EQUALS,array", "NOT_IN,array"})
    void negativeComparisonRequiresScalarAnnotation(Operator operator, String key) {
        var body = json.objectNode();
        var annotations = body.putObject("metadata").putObject("annotations");
        annotations.putObject("object").put("child", 1);
        annotations.putArray("array").add(1);
        var item = new Image("1", new Address(type, "", "sample"), body, Map.of());
        var predicate = new ScopePredicate(Source.ANNOTATION, key, Scalar.STRING, operator, List.of(json.stringNode("1")));
        var exists = new ScopePredicate(Source.ANNOTATION, key, Scalar.STRING, Operator.EXISTS, List.of());
        assertTrue(exists.matches(item));
        assertFalse(predicate.matches(item));
    }
}
