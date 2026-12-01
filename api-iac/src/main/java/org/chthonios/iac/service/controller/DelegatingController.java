package org.chthonios.iac.service.controller;

import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.model.core.Resource;

/**
 * Abstract base class for decorator controllers that delegate to an inner {@link ResourceController}.
 *
 * <p>Provides before/after hook methods for each lifecycle verb, allowing subclasses to intercept
 * the flow at any stage without re-implementing the full delegation chain. The default
 * implementations of the hooks are pass-through (return input unchanged or do nothing).</p>
 *
 * @since 1.0.0
 */
public abstract class DelegatingController implements ResourceController {

    /** The inner controller to which operations are delegated. */
    protected ResourceController delegate;

    /**
     * Creates a {@code DelegatingController} with no inner delegate.
     */
    public DelegatingController() {
    }

    /**
     * Creates a {@code DelegatingController} wrapping the given inner controller.
     *
     * @param delegate the inner controller to delegate to
     */
    public DelegatingController(ResourceController delegate) {
        this.delegate = delegate;
    }

    /**
     * Returns the inner delegate controller.
     *
     * @return the delegate
     */
    public ResourceController getDelegate() {
        return delegate;
    }

    /**
     * Sets the inner delegate controller.
     *
     * @param delegate the delegate to set
     */
    public void setDelegate(ResourceController delegate) {
        this.delegate = delegate;
    }

    /**
     * {@inheritDoc}
     */
    public String getApiVersion() {
        return delegate.getApiVersion();
    }

    /**
     * {@inheritDoc}
     */
    public String getKind() {
        return delegate.getKind();
    }

    /**
     * Hook called before delegating to {@link #createResource(Resource)}.
     *
     * @param resource the resource about to be created
     * @return the (potentially modified) resource to pass to the delegate
     * @throws Exception if pre-processing fails
     */
    protected Resource beforeCreate(Resource resource) throws Exception {
        return resource;
    }

    /**
     * {@inheritDoc}
     */
    public Resource createResource(Resource resource) throws Exception {
        return afterCreate(delegate.createResource(beforeCreate(resource)));
    }

    /**
     * Hook called after {@link #createResource(Resource)} returns from the delegate.
     *
     * @param resource the resource returned by the delegate
     * @return the (potentially modified) resource to return to the caller
     * @throws Exception if post-processing fails
     */
    protected Resource afterCreate(Resource resource) throws Exception {
        return resource;
    }

    /**
     * Hook called before delegating to {@link #updateResource(Resource)}.
     *
     * @param resource the resource about to be updated
     * @return the (potentially modified) resource to pass to the delegate
     * @throws Exception if pre-processing fails
     */
    protected Resource beforeUpdate(Resource resource) throws Exception {
        return resource;
    }

    /**
     * {@inheritDoc}
     */
    public Resource updateResource(Resource resource) throws Exception {
        return afterUpdate(delegate.updateResource(beforeUpdate(resource)));
    }

    /**
     * Hook called after {@link #updateResource(Resource)} returns from the delegate.
     *
     * @param resource the resource returned by the delegate
     * @return the (potentially modified) resource to return to the caller
     * @throws Exception if post-processing fails
     */
    protected Resource afterUpdate(Resource resource) throws Exception {
        return resource;
    }

    /**
     * Hook called before delegating to {@link #patchResource(String, String, Object)}.
     *
     * @param namespace the resource namespace
     * @param name      the resource name
     * @param spec      the patch spec
     * @return the (potentially modified) spec to pass to the delegate
     * @throws Exception if pre-processing fails or patch is not supported
     */
    protected Object beforePatch(String namespace, String name, Object spec) throws Exception {
        throw new BadRequestException(String.format("Update not supported for %s/%s", getApiVersion(), getKind()));
    }

    /**
     * {@inheritDoc}
     */
    public Resource patchResource(String namespace, String name, Object spec) throws Exception {
        return afterPatch(delegate.patchResource(namespace, name, beforePatch(namespace, name, spec)));
    }

    /**
     * Hook called after {@link #patchResource(String, String, Object)} returns from the delegate.
     *
     * @param resource the resource returned by the delegate
     * @return the (potentially modified) resource to return to the caller
     * @throws Exception if post-processing fails
     */
    protected Resource afterPatch(Resource resource) throws Exception {
        return resource;
    }

    /**
     * Hook called before delegating to {@link #getResource(String, String)}.
     *
     * @param namespace the resource namespace
     * @param name      the resource name
     * @throws Exception if pre-processing fails
     */
    protected void beforeGet(String namespace, String name) throws Exception {
    }

    /**
     * {@inheritDoc}
     */
    public Resource getResource(String namespace, String name) throws Exception {
        beforeGet(namespace, name);
        return afterGet(namespace, name, delegate.getResource(namespace, name));
    }

    /**
     * Hook called after {@link #getResource(String, String)} returns from the delegate.
     *
     * @param namespace the resource namespace
     * @param name      the resource name
     * @param resource  the resource returned by the delegate
     * @return the (potentially modified) resource to return to the caller
     * @throws Exception if post-processing fails
     */
    protected Resource afterGet(String namespace, String name, Resource resource) throws Exception {
        return resource;
    }

    /**
     * Hook called before delegating to {@link #listResource(Resource)}.
     *
     * @param resource the resource about to be listed
     * @return the (potentially modified) resource to pass to the delegate
     * @throws Exception if pre-processing fails
     */
    protected Resource beforeList(Resource resource) throws Exception {
        return resource;
    }

    /**
     * {@inheritDoc}
     */
    public Resource listResource(Resource resource) throws Exception {
        return afterList(delegate.listResource(beforeList(resource)));
    }

    /**
     * Hook called after {@link #listResource(Resource)} returns from the delegate.
     *
     * @param resource the resource returned by the delegate
     * @return the (potentially modified) resource to return to the caller
     * @throws Exception if post-processing fails
     */
    protected Resource afterList(Resource resource) throws Exception {
        return resource;
    }

    /**
     * Hook called before delegating to {@link #deleteResource(String, String)}.
     *
     * @param namespace the resource namespace
     * @param name      the resource name
     * @throws Exception if pre-processing fails
     */
    protected void beforeDelete(String namespace, String name) throws Exception {
    }

    /**
     * {@inheritDoc}
     */
    public Resource deleteResource(String namespace, String name) throws Exception {
        beforeDelete(namespace, name);
        return afterDelete(delegate.deleteResource(namespace, name), namespace, name);
    }

    /**
     * Hook called after {@link #deleteResource(String, String)} returns from the delegate.
     *
     * @param resource  the resource returned by the delegate
     * @param namespace the resource namespace
     * @param name      the resource name
     * @return the (potentially modified) resource to return to the caller
     * @throws Exception if post-processing fails
     */
    protected Resource afterDelete(Resource resource, String namespace, String name) throws Exception {
        return resource;
    }

    /**
     * Hook called before delegating to {@link #execute(String, String, String, Object)}.
     *
     * @param namespace the resource namespace
     * @param name      the resource name
     * @param verb      the execute verb
     * @param context   the execution context
     * @return the (potentially modified) context to pass to the delegate
     * @throws Exception if pre-processing fails
     */
    protected Object beforeExecute(String namespace, String name, String verb, Object context) throws Exception {
        return context;
    }

    /**
     * {@inheritDoc}
     */
    public Object execute(String namespace, String name, String verb, Object context) throws Exception {
        return afterExecute(namespace, name, verb, context, delegate.execute(namespace, name, verb, beforeExecute(namespace, name, verb, context)));
    }

    /**
     * Hook called after {@link #execute(String, String, String, Object)} returns from the delegate.
     *
     * @param namespace the resource namespace
     * @param name      the resource name
     * @param verb      the execute verb
     * @param context   the execution context
     * @param result    the result returned by the delegate
     * @return the (potentially modified) result to return to the caller
     * @throws Exception if post-processing fails
     */
    protected Object afterExecute(String namespace, String name, String verb, Object context, Object result) throws Exception {
        return result;
    }
}
