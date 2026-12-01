package org.chthonios.iac.model.core;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * Defines a resource access rule, constraining which API groups, resource kinds, named resources,
 * and verbs are permitted. Used within RBAC role specs and log policy binding specs.
 *
 * @since 1.0.0
 */
public class ResourceRule {

    /** The API groups this rule applies to. */
    List<String> apiGroups;
    /** The resource kinds this rule applies to. */
    List<String> resources;
    /** Specific resource names this rule applies to; empty means all names. */
    List<String> resourceNames;
    /** The verbs this rule permits (e.g. {@code get}, {@code list}, {@code create}). */
    List<String> verbs;

    /** Scoping mode; {@code null} treated as {@link ResourceRuleScope#Kind} for backward compatibility with pre-scope bindings. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    ResourceRuleScope scope;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public ResourceRule() {
    }

    /**
     * Constructs a {@code ResourceRule} with the given verbs, resources, names, and API groups.
     *
     * @param verbs         the permitted verbs
     * @param resources     the resource kinds
     * @param resourceNames specific resource names; empty means all
     * @param apiGroups     the API groups
     */
    public ResourceRule(List<String> verbs, List<String> resources, List<String> resourceNames, List<String> apiGroups) {
        this(verbs, resources, resourceNames, apiGroups, null);
    }

    /**
     * Constructs a {@code ResourceRule} with all fields including scope.
     *
     * @param verbs         the permitted verbs
     * @param resources     the resource kinds
     * @param resourceNames specific resource names; empty means all
     * @param apiGroups     the API groups
     * @param scope         the scoping mode ({@code null} treated as {@link ResourceRuleScope#Kind})
     */
    public ResourceRule(List<String> verbs, List<String> resources, List<String> resourceNames, List<String> apiGroups, ResourceRuleScope scope) {
        this.verbs = verbs;
        this.resources = resources;
        this.resourceNames = resourceNames;
        this.apiGroups = apiGroups;
        this.scope = scope;
    }

    /**
     * Returns the API groups.
     *
     * @return the list of API group strings
     */
    public List<String> getApiGroups() {
        return apiGroups;
    }

    /**
     * Sets the API groups.
     *
     * @param apiGroups the list of API group strings to set
     */
    public void setApiGroups(List<String> apiGroups) {
        this.apiGroups = apiGroups;
    }

    /**
     * Returns the resource kinds.
     *
     * @return the list of resource kind strings
     */
    public List<String> getResources() {
        return resources;
    }

    /**
     * Returns the specific resource names.
     *
     * @return the list of resource name strings
     */
    public List<String> getResourceNames() {
        return resourceNames;
    }

    /**
     * Sets the resource kinds.
     *
     * @param resources the list of resource kind strings to set
     */
    public void setResources(List<String> resources) {
        this.resources = resources;
    }

    /**
     * Sets the specific resource names.
     *
     * @param resourceNames the list of resource name strings to set
     */
    public void setResourceNames(List<String> resourceNames) {
        this.resourceNames = resourceNames;
    }

    /**
     * Returns the permitted verbs.
     *
     * @return the list of verb strings
     */
    public List<String> getVerbs() {
        return verbs;
    }

    /**
     * Sets the permitted verbs.
     *
     * @param verbs the list of verb strings to set
     */
    public void setVerbs(List<String> verbs) {
        this.verbs = verbs;
    }

    /**
     * Returns the scope mode for this rule.
     *
     * @return the {@link ResourceRuleScope}, or {@code null} (treated as {@link ResourceRuleScope#Kind})
     */
    public ResourceRuleScope getScope() {
        return scope;
    }

    /**
     * Sets the scope mode for this rule.
     *
     * @param scope the {@link ResourceRuleScope} to set
     */
    public void setScope(ResourceRuleScope scope) {
        this.scope = scope;
    }

    @Override
    public String toString() {
        return "ResourceRule{" +
                "apiGroups=" + apiGroups +
                ", resources=" + resources +
                ", resourceNames=" + resourceNames +
                ", verbs=" + verbs +
                ", scope=" + scope +
                '}';
    }
}
