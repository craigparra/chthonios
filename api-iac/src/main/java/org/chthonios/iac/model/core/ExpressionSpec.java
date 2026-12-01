package org.chthonios.iac.model.core;

/**
 * Spec for an {@link Expression} resource, capturing the scripting language identifier and the
 * expression body to be evaluated.
 *
 * @since 1.0.0
 */
public class ExpressionSpec {

    /** The scripting language identifier (e.g. {@code groovy}, {@code javascript}, {@code jsonpath}). */
    private String lang;
    /** The expression body to evaluate. */
    private String expression;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public ExpressionSpec() {
    }

    /**
     * Constructs an {@code ExpressionSpec} with the given language and expression body.
     *
     * @param lang       the scripting language identifier
     * @param definition the expression body
     */
    public ExpressionSpec(String lang, String definition) {
        this.lang = lang;
        this.expression = definition;
    }

    /**
     * Returns the scripting language identifier.
     *
     * @return the language string
     */
    public String getLang() {
        return lang;
    }

    /**
     * Sets the scripting language identifier.
     *
     * @param lang the language string to set
     */
    public void setLang(String lang) {
        this.lang = lang;
    }

    /**
     * Returns the expression body.
     *
     * @return the expression string
     */
    public String getExpression() {
        return expression;
    }

    /**
     * Sets the expression body.
     *
     * @param expression the expression string to set
     */
    public void setExpression(String expression) {
        this.expression = expression;
    }

    @Override
    public String toString() {
        return "ExpressionSpec{" +
                ", lang='" + lang + '\'' +
                ", expression=" + expression +
                '}';
    }
}
