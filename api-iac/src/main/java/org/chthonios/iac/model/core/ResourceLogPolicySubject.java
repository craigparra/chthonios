package org.chthonios.iac.model.core;

import java.util.List;

/**
 * Defines the subject scope for a log policy binding, identifying the set of resource kinds and
 * named resources to which the binding applies. Used within {@link ResourceLogPolicyBindingSpec}
 * to constrain which resources are matched.
 *
 * @since 1.0.0
 */
public class ResourceLogPolicySubject {

    /** The API groups the subject applies to. */
    List<String> apiGroups;
    /** The resource kinds the subject applies to. */
    List<String> resources;
    /** Specific resource names the subject applies to; empty means all names. */
    List<String> resourceNames;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public ResourceLogPolicySubject() {
    }

    /**
     * Constructs a {@code ResourceLogPolicySubject} with the given resources, names, and API groups.
     *
     * @param resources     the resource kinds
     * @param resourceNames specific resource names; empty means all
     * @param apiGroups     the API groups
     */
    public ResourceLogPolicySubject(List<String> resources, List<String> resourceNames, List<String> apiGroups) {
        this.resources = resources;
        this.resourceNames = resourceNames;
        this.apiGroups = apiGroups;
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

    @Override
    public String toString() {
        return "ResourceLogPolicyBindingSpec{" +
                "apiGroups=" + apiGroups +
                ", resources=" + resources +
                ", resourceNames=" + resourceNames +
                '}';
    }
}
