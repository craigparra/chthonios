package org.chthonios.iac.service.scope;

import tools.jackson.databind.JsonNode;
import java.util.List;
import java.util.Objects;
import static org.chthonios.iac.service.scope.ScopeTypes.require;

/** Compares a label, annotation or index of a resource with typed operands. */
record ScopePredicate(Source source, String key, Scalar scalar, Operator operator, List<JsonNode> operands) {
    /** Where a predicate reads its value. */
    enum Source { LABEL, ANNOTATION, INDEX }
    /** The type of the values that a predicate compares. */
    enum Scalar {
        STRING, NUMBER, BOOLEAN, NULL;

        /** Returns whether a value has this type. */
        boolean accepts(JsonNode value) {
            return switch (this) {
                case STRING -> value.isString();
                case NUMBER -> value.isNumber();
                case BOOLEAN -> value.isBoolean();
                case NULL -> value.isNull();
            };
        }
    }
    /** How a predicate compares a value with its operands. */
    enum Operator {
        EQUALS, IN, NOT_EQUALS, NOT_IN, EXISTS, DOES_NOT_EXIST,
        GREATER_THAN, GREATER_THAN_OR_EQUAL, LESS_THAN, LESS_THAN_OR_EQUAL
    }

    ScopePredicate {
        Objects.requireNonNull(source);
        require(key != null && !key.isEmpty(), "Empty predicate key");
        operands = operands.stream().map(JsonNode::deepCopy).toList();
        validate(scalar, operator, operands, source == Source.INDEX);
    }

    /**
     * Requires a comparison to have the right number and type of operands. Ordering applies only to strings and
     * numbers, where the caller allows it.
     */
    static void validate(Scalar scalar, Operator operator, List<JsonNode> operands, boolean ordered) {
        Objects.requireNonNull(scalar);
        int count = operands.size();
        switch (operator) {
            case EXISTS, DOES_NOT_EXIST -> require(count == 0, "Presence takes no operands");
            case IN, NOT_IN -> require(count > 0, "Membership requires operands");
            case EQUALS, NOT_EQUALS -> require(count == 1, "Equality requires one operand");
            default -> require(count == 1 && ordered
                    && (scalar == Scalar.STRING || scalar == Scalar.NUMBER), "Invalid ordered comparison");
        }
        require(operands.stream().allMatch(scalar::accepts), "Incompatible operand");
    }

    /** Returns whether a resource satisfies this predicate. */
    boolean matches(Image image) {
        var value = switch (source) {
            case INDEX -> image.index(key);
            case LABEL -> image.metadata("labels", key);
            case ANNOTATION -> image.metadata("annotations", key);
        };
        boolean present = value != null && !(source == Source.INDEX && value.isNull());
        if (source == Source.INDEX && present) require(scalar.accepts(value), "Incompatible index value");
        return test(scalar, operator, operands, value, present);
    }

    /**
     * Compares a value with operands. A missing value satisfies only {@code DOES_NOT_EXIST}, and a value of another
     * type satisfies only the negative operators.
     */
    static boolean test(Scalar scalar, Operator operator, List<JsonNode> operands, JsonNode value, boolean present) {
        if (operator == Operator.EXISTS) return present;
        if (operator == Operator.DOES_NOT_EXIST) return !present;
        if (!present || value.isContainer()) return false;
        if (!scalar.accepts(value)) return operator == Operator.NOT_EQUALS || operator == Operator.NOT_IN;

        return switch (operator) {
            case EQUALS, IN -> operands.stream().anyMatch(v -> equal(value, v));
            case NOT_EQUALS, NOT_IN -> operands.stream().noneMatch(v -> equal(value, v));
            case GREATER_THAN -> compare(scalar, operands, value) > 0;
            case GREATER_THAN_OR_EQUAL -> compare(scalar, operands, value) >= 0;
            case LESS_THAN -> compare(scalar, operands, value) < 0;
            case LESS_THAN_OR_EQUAL -> compare(scalar, operands, value) <= 0;
            default -> throw new IllegalStateException();
        };
    }

    private static boolean equal(JsonNode left, JsonNode right) {
        return left.isNumber() && right.isNumber() ? left.decimalValue().compareTo(right.decimalValue()) == 0
                : left.equals(right);
    }

    private static int compare(Scalar scalar, List<JsonNode> operands, JsonNode value) {
        var operand = operands.getFirst();
        return scalar == Scalar.NUMBER ? value.decimalValue().compareTo(operand.decimalValue())
                : value.stringValue().compareTo(operand.stringValue());
    }
}
