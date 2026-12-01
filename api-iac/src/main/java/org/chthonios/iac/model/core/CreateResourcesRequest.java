package org.chthonios.iac.model.core;

/**
 * Request payload for a bulk resource creation operation, bundling the resources to create
 * with optional {@link ResourceSelectors} that control the operation scope.
 *
 * @since 1.0.0
 */
public class CreateResourcesRequest {

    /** Optional selectors constraining which resources are affected. */
    private ResourceSelectors selectors;
    /** The resource payload to create; may be a single {@link Resource} or a collection. */
    private Object resources;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public CreateResourcesRequest() {
    }

    /**
     * Constructs a request with the given resources and an empty selector set.
     *
     * @param resources the resource payload to create
     */
    public CreateResourcesRequest(Object resources) {
        this.resources = resources;
        this.selectors = ResourceSelectors.emptySet();
    }

    /**
     * Constructs a request with the given resources and selectors.
     *
     * @param resources the resource payload to create
     * @param selectors the selectors to apply to the operation
     */
    public CreateResourcesRequest(Object resources, ResourceSelectors selectors) {
        this.resources = resources;
        this.selectors = selectors;
    }

    /**
     * Returns the resource selectors for this request.
     *
     * @return the {@link ResourceSelectors} instance
     */
    public ResourceSelectors getSelectors() {
        return selectors;
    }

    /**
     * Sets the resource selectors for this request.
     *
     * @param selectors the {@link ResourceSelectors} to set
     */
    public void setSelectors(ResourceSelectors selectors) {
        this.selectors = selectors;
    }

    /**
     * Returns the resource payload.
     *
     * @return the resources object
     */
    public Object getResources() {
        return resources;
    }

    /**
     * Sets the resource payload.
     *
     * @param resources the resources object to set
     */
    public void setResources(Object resources) {
        this.resources = resources;
    }
}
