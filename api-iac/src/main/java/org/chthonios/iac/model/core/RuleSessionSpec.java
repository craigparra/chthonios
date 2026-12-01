package org.chthonios.iac.model.core;

import java.util.List;
import java.util.Map;

/**
 * Spec for a {@link RuleSession} resource. Identifies which rule sets to load via a
 * {@link LabelSelector} and which resource kinds (mapped to their namespaces) to include
 * in the Drools working memory when the session is executed.
 *
 * @since 1.0.0
 */
public class RuleSessionSpec {

    /** Label selector identifying which {@link RuleSet} resources participate in this session. */
    private LabelSelector ruleSetSelector;
    /**
     * Map from API group/kind identifier to list of namespaces from which resources of that
     * kind are loaded into the Drools working memory.
     */
    private Map<String, List<String>> kinds;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public RuleSessionSpec() {
    }

    /**
     * Constructs a {@code RuleSessionSpec} with a rule-set selector.
     *
     * @param ruleSetSelector the label selector for rule sets
     */
    public RuleSessionSpec(LabelSelector ruleSetSelector) {
        this.ruleSetSelector = ruleSetSelector;
    }

    /**
     * Returns the label selector identifying which rule sets to include.
     *
     * @return the {@link LabelSelector} instance
     */
    public LabelSelector getRuleSetSelector() {
        return ruleSetSelector;
    }

    /**
     * Sets the label selector identifying which rule sets to include.
     *
     * @param ruleSetSelector the {@link LabelSelector} to set
     */
    public void setRuleSetSelector(LabelSelector ruleSetSelector) {
        this.ruleSetSelector = ruleSetSelector;
    }

    /**
     * Returns the map of kind identifiers to namespace lists for working-memory population.
     *
     * @return the kinds map
     */
    public Map<String, List<String>> getKinds() {
        return kinds;
    }

    /**
     * Sets the map of kind identifiers to namespace lists.
     *
     * @param kinds the kinds map to set
     */
    public void setKinds(Map<String, List<String>> kinds) {
        this.kinds = kinds;
    }

    @Override
    public String toString() {
        return "RuleSessionSpec{" +
                "ruleSetSelector=" + ruleSetSelector +
                ", kinds=" + kinds +
                '}';
    }
}
