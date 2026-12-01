package org.chthonios.iac.model.core;

/**
 * IAC resource representing a Drools rule session. A {@code RuleSession} configures the
 * rule-set selection (via a {@link LabelSelector}) and the resource kinds to include in the
 * working memory when the session is fired.
 *
 * @since 1.0.0
 */
public class RuleSession extends Resource {

    /** Spec describing the rule session configuration. */
    protected RuleSessionSpec spec;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public RuleSession() {
    }

    /**
     * Constructs a {@code RuleSession} with the given metadata and spec.
     *
     * @param metadata the resource metadata
     * @param spec     the rule session spec
     */
    public RuleSession(ResourceMetadata metadata, RuleSessionSpec spec) {
        super("iac.chthonios.org/v1", "RuleSession", metadata);
        this.spec = spec;
    }

    /**
     * Returns the rule session spec.
     *
     * @return the {@link RuleSessionSpec} instance
     */
    @Override
    public RuleSessionSpec getSpec() {
        return spec;
    }

    /**
     * Sets the rule session spec.
     *
     * @param spec the {@link RuleSessionSpec} to set
     */
    public void setSpec(RuleSessionSpec spec) {
        this.spec = spec;
    }
}
