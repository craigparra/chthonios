package org.chthonios.iac.model.core;

/**
 * IAC resource representing a boolean predicate expression. A {@code Predicate} is a specialised
 * {@link Expression} that is expected to evaluate to a boolean result, used in label selectors,
 * rule conditions, and resource filter pipelines.
 *
 * @since 1.0.0
 */
public class Predicate extends Expression {

    /**
     * Default no-arg constructor for deserialisation.
     */
    public Predicate() {
    }

    /**
     * Constructs a {@code Predicate} with the given metadata and expression spec.
     *
     * @param metadata the resource metadata
     * @param spec     the expression spec containing the predicate language and body
     */
    public Predicate(ResourceMetadata metadata, ExpressionSpec spec) {
        super("iac.chthonios.org/v1", "Predicate", metadata, spec);
    }

}
