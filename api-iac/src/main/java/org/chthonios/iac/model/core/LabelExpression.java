package org.chthonios.iac.model.core;

import java.util.List;

/**
 * A label selector expression that applies a set-based operator to a label key and a list of
 * values. Used within a {@link LabelSelector} to express complex label-matching requirements.
 *
 * @since 1.0.0
 */
public class LabelExpression {

    /** The label key this expression applies to. */
    private String key;
    /** The set-based operator to apply. */
    private LabelSelectorOperator operator;
    /** The value set used by the operator. */
    private List<String> values;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public LabelExpression() {
    }

    /**
     * Constructs a {@code LabelExpression} with the given key, operator, and values.
     *
     * @param key      the label key
     * @param operator the set-based operator
     * @param values   the value set
     */
    public LabelExpression(String key, LabelSelectorOperator operator, List<String> values) {
        this.key = key;
        this.operator = operator;
        this.values = values;
    }

    /**
     * Returns the label key.
     *
     * @return the key string
     */
    public String getKey() {
        return key;
    }

    /**
     * Sets the label key.
     *
     * @param key the key string to set
     */
    public void setKey(String key) {
        this.key = key;
    }

    /**
     * Returns the set-based operator.
     *
     * @return the {@link LabelSelectorOperator} value
     */
    public LabelSelectorOperator getOperator() {
        return operator;
    }

    /**
     * Sets the set-based operator.
     *
     * @param operator the {@link LabelSelectorOperator} to set
     */
    public void setOperator(LabelSelectorOperator operator) {
        this.operator = operator;
    }

    /**
     * Returns the value set.
     *
     * @return the list of values
     */
    public List<String> getValues() {
        return values;
    }

    /**
     * Sets the value set.
     *
     * @param values the list of values to set
     */
    public void setValues(List<String> values) {
        this.values = values;
    }

    @Override
    public String toString() {
        return "LabelExpression{" +
                "key='" + key + '\'' +
                ", operator=" + operator +
                ", values=" + values +
                '}';
    }
}
