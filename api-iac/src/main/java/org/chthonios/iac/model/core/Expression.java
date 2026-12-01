package org.chthonios.iac.model.core;

/**
 * IAC resource representing an expression that can be evaluated by a scripting engine. Expressions
 * are used in rule conditions, predicate filters, and custom resource advice actions. The scripting
 * language and expression body are captured in the {@link ExpressionSpec}.
 *
 * @since 1.0.0
 */
public class Expression extends Resource {

    /** Spec containing the language identifier and expression body. */
    protected ExpressionSpec spec;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public Expression() {
    }

    /**
     * Constructs an {@code Expression} with the given metadata and spec.
     *
     * @param metadata the resource metadata
     * @param spec     the expression spec
     */
    public Expression(ResourceMetadata metadata, ExpressionSpec spec) {
        super("iac.chthonios.org/v1", "Expression", metadata);
        this.spec = spec;
    }

    /**
     * Constructs an {@code Expression} with a custom API version and kind.
     *
     * @param apiVersion the API version string
     * @param kind       the resource kind
     * @param metadata   the resource metadata
     * @param spec       the expression spec
     */
    public Expression(String apiVersion, String kind, ResourceMetadata metadata, ExpressionSpec spec) {
        super(apiVersion, kind, metadata);
        this.spec = spec;
    }

    /**
     * Returns the expression spec.
     *
     * @return the {@link ExpressionSpec} instance
     */
    @Override
    public ExpressionSpec getSpec() {
        return spec;
    }

    /**
     * Sets the expression spec.
     *
     * @param spec the {@link ExpressionSpec} to set
     */
    public void setSpec(ExpressionSpec spec) {
        this.spec = spec;
    }

}
