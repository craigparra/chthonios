package org.chthonios.iac.service.controller;

import org.chthonios.iac.model.core.Resource;

/**
 * A pass-through {@link ResourceController} that returns input resources unchanged.
 *
 * <p>Used as the innermost controller in decorator chains when no specific persistence or
 * business logic is required — the chain above (schema validation, RBAC, store-and-forward)
 * handles all meaningful processing. All verbs are supported and return their input or
 * {@code null} for operations where no resource is expected back.</p>
 *
 * @since 1.0.0
 */
public class NoopController extends DefaultController {

    /**
     * Creates a {@code NoopController} with no API version or kind set.
     */
    public NoopController() {
    }

    /**
     * Creates a {@code NoopController} for the given API version and kind.
     *
     * @param apiVersion the API version
     * @param kind       the resource kind
     */
    public NoopController(String apiVersion, String kind) {
        super(apiVersion, kind);
    }

    /**
     * {@inheritDoc}
     */
    public Resource createResource(Resource resource) throws Exception {
        return resource;
    }

    /**
     * {@inheritDoc}
     */
    public Resource updateResource(Resource resource) throws Exception {
        return resource;
    }

    /**
     * {@inheritDoc}
     */
    public Resource patchResource(String namespace, String name, Object spec) throws Exception {
        return null;
    }

    /**
     * {@inheritDoc}
     */
    public Resource getResource(String namespace, String name) throws Exception {
        return null;
    }

    /**
     * {@inheritDoc}
     */
    public Resource listResource(Resource resource) throws Exception {
        return resource;
    }

    /**
     * {@inheritDoc}
     */
    public Resource deleteResource(String namespace, String name) throws Exception {
        return null;
    }

    /**
     * {@inheritDoc}
     */
    public Object execute(String namespace, String name, String verb, Object context) throws Exception {
        return context;
    }
}
