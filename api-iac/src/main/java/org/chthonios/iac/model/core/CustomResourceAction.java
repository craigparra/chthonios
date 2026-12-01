package org.chthonios.iac.model.core;

/**
 * Describes a single action to be executed as part of a {@link CustomResourceAdvice}. An action
 * may target a Camel URI directly, inline an {@link ExpressionSpec}, inline a rule set, or
 * reference any of these by name via the {@code *Ref} fields.
 *
 * @since 1.0.0
 */
public class CustomResourceAction {

    /** Direct Camel endpoint URI to invoke. */
    private String uri;
    /** Inline expression spec to evaluate. */
    private ExpressionSpec expression;
    /** Inline rule-set object (may be a raw {@code Map} or DRL {@code String}). */
    private Object ruleSet;

    /** Name reference to a registered {@link Route} resource. */
    private String routeRef;
    /** Name reference to a registered {@link Expression} resource. */
    private String expressionRef;
    /** Name reference to a registered {@link RuleSet} resource. */
    private String ruleSetRef;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public CustomResourceAction() {
    }

    /**
     * Returns the direct Camel endpoint URI.
     *
     * @return the URI string, or {@code null} if not set
     */
    public String getUri() {
        return uri;
    }

    /**
     * Sets the direct Camel endpoint URI.
     *
     * @param uri the URI string to set
     */
    public void setUri(String uri) {
        this.uri = uri;
    }

    /**
     * Returns the inline expression spec.
     *
     * @return the {@link ExpressionSpec}, or {@code null} if not set
     */
    public ExpressionSpec getExpression() {
        return expression;
    }

    /**
     * Sets the inline expression spec.
     *
     * @param expression the {@link ExpressionSpec} to set
     */
    public void setExpression(ExpressionSpec expression) {
        this.expression = expression;
    }

    /**
     * Returns the inline rule-set object.
     *
     * @return the rule-set object, or {@code null} if not set
     */
    public Object getRuleSet() {
        return ruleSet;
    }

    /**
     * Sets the inline rule-set object.
     *
     * @param ruleset the rule-set object to set
     */
    public void setRuleSet(Object ruleset) {
        this.ruleSet = ruleset;
    }

    /**
     * Returns the route resource reference name.
     *
     * @return the route reference string, or {@code null} if not set
     */
    public String getRouteRef() {
        return routeRef;
    }

    /**
     * Sets the route resource reference name.
     *
     * @param routeRef the route reference string to set
     */
    public void setRouteRef(String routeRef) {
        this.routeRef = routeRef;
    }

    /**
     * Returns the expression resource reference name.
     *
     * @return the expression reference string, or {@code null} if not set
     */
    public String getExpressionRef() {
        return expressionRef;
    }

    /**
     * Sets the expression resource reference name.
     *
     * @param expressionRef the expression reference string to set
     */
    public void setExpressionRef(String expressionRef) {
        this.expressionRef = expressionRef;
    }

    /**
     * Returns the rule-set resource reference name.
     *
     * @return the rule-set reference string, or {@code null} if not set
     */
    public String getRuleSetRef() {
        return ruleSetRef;
    }

    /**
     * Sets the rule-set resource reference name.
     *
     * @param rulesetRef the rule-set reference string to set
     */
    public void setRuleSetRef(String rulesetRef) {
        this.ruleSetRef = rulesetRef;
    }

    @Override
    public String
    toString() {
        return "CustomResourceAction{" +
                "uri='" + uri + '\'' +
                ", expression=" + expression +
                ", ruleset=" + ruleSet +
                ", routeRef='" + routeRef + '\'' +
                ", expressionRef='" + expressionRef + '\'' +
                ", rulesetRef='" + ruleSetRef + '\'' +
                '}';
    }
}
