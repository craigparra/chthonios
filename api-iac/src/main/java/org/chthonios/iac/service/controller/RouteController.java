package org.chthonios.iac.service.controller;

import org.chthonios.iac.model.core.Resource;

/**
 * Controller for the {@code Route} resource kind that manages Camel dynamic routes.
 *
 * <p>On create and update, adds the route DSL defined in the resource spec to the running
 * Camel context. On delete, stops and removes the route from the context. On {@code execute},
 * sends a message to the route's endpoint and returns the response.</p>
 *
 * @since 1.0.0
 */
public class RouteController extends DefaultController {

    public RouteController(String apiVersion, String kind) {
        super(apiVersion, kind);
    }

    public Resource createResource(Resource resource) throws Exception {
        return resource;
    }

    public Resource updateResource(Resource resource) throws Exception {
        return resource;
    }

    public Resource getResource(String namespace, String name) throws Exception {
        return null;
    }

    public Resource listResource(Resource resource) throws Exception {
        return resource;
    }

    public Resource deleteResource(String namespace, String name) throws Exception {
        return null;
    }
}
