package org.chthonios.iac.model.core;

import java.util.List;

/**
 * Defines an advice intercept point for a {@link CustomResourceDefinition}, specifying whether
 * actions fire before or after one or more verbs are executed. Used to attach pre- or post-processing
 * logic to custom resource lifecycle operations.
 *
 * @since 1.0.0
 */
public class CustomResourceAdvice {

    /**
     * Enumeration of advice intercept positions.
     *
     * @since 1.0.0
     */
    public enum Advice {
        /** Actions fire before the target verb executes. */
        before,
        /** Actions fire after the target verb executes. */
        after
    }

    /** The intercept position: {@code before} or {@code after} the target verbs. */
    private Advice advice;
    /** The verbs this advice applies to (e.g. {@code create}, {@code update}, {@code delete}). */
    private List<String> verbs;
    /** The list of actions to execute at the intercept point. */
    private List<CustomResourceAction> actions;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public CustomResourceAdvice() {
    }

    /**
     * Returns the advice intercept position.
     *
     * @return the {@link Advice} value
     */
    public Advice getAdvice() {
        return advice;
    }

    /**
     * Sets the advice intercept position.
     *
     * @param advice the {@link Advice} value to set
     */
    public void setAdvice(Advice advice) {
        this.advice = advice;
    }

    /**
     * Returns the list of verbs this advice applies to.
     *
     * @return the verb list
     */
    public List<String> getVerbs() {
        return verbs;
    }

    /**
     * Sets the list of verbs this advice applies to.
     *
     * @param verbs the verb list to set
     */
    public void setVerbs(List<String> verbs) {
        this.verbs = verbs;
    }

    /**
     * Returns the list of actions to execute at the intercept point.
     *
     * @return the list of {@link CustomResourceAction} instances
     */
    public List<CustomResourceAction> getActions() {
        return actions;
    }

    /**
     * Sets the list of actions to execute at the intercept point.
     *
     * @param actions the list of {@link CustomResourceAction} instances to set
     */
    public void setActions(List<CustomResourceAction> actions) {
        this.actions = actions;
    }

    @Override
    public String toString() {
        return "CustomResourceVerbActions{" +
                "advice=" + advice +
                ", verbs=" + verbs +
                ", actions=" + actions +
                '}';
    }
}
