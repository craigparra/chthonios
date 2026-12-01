package org.chthonios.iac.model.core;

import java.util.List;
import java.util.Map;

/**
 * A label selector combining equality-based match labels and set-based match expressions.
 * Used to filter resources by their label sets, following a Kubernetes-style selector model.
 *
 * @since 1.0.0
 */
public class LabelSelector {

    /** Equality-based label matchers: each entry must match exactly. */
    private Map<String,String> matchLabels;
    /** Set-based label matchers using {@link LabelExpression} operators. */
    private List<LabelExpression> matchExpressions;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public LabelSelector() {
    }

    /**
     * Constructs a {@code LabelSelector} with equality and set-based matchers.
     *
     * @param matchLabels      the equality-based label map
     * @param matchExpressions the set-based expression list
     */
    public LabelSelector(Map<String, String> matchLabels, List<LabelExpression> matchExpressions) {
        this.matchLabels = matchLabels;
        this.matchExpressions = matchExpressions;
    }

    /**
     * Returns the equality-based match labels.
     *
     * @return the match labels map
     */
    public Map<String, String> getMatchLabels() {
        return matchLabels;
    }

    /**
     * Sets the equality-based match labels.
     *
     * @param matchLabels the match labels map to set
     */
    public void setMatchLabels(Map<String, String> matchLabels) {
        this.matchLabels = matchLabels;
    }

    /**
     * Returns the set-based match expressions.
     *
     * @return the list of {@link LabelExpression} instances
     */
    public List<LabelExpression> getMatchExpressions() {
        return matchExpressions;
    }

    /**
     * Sets the set-based match expressions.
     *
     * @param matchExpressions the list of {@link LabelExpression} instances to set
     */
    public void setMatchExpressions(List<LabelExpression> matchExpressions) {
        this.matchExpressions = matchExpressions;
    }

    @Override
    public String toString() {
        return "LabelSelector{" +
                "matchLabels=" + matchLabels +
                ", matchExpressions=" + matchExpressions +
                '}';
    }
}
