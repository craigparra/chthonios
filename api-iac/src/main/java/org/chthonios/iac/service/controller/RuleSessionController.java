package org.chthonios.iac.service.controller;

import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.RuleSet;

/**
 * Controller for the {@code RuleSession} resource kind that executes Drools rule sessions.
 *
 * <p>On {@code execute}, loads the referenced {@link RuleSet},
 * creates a KIE stateful session, inserts the context payload as a fact, fires all rules,
 * and returns the resulting global or context object.</p>
 *
 * @since 1.0.0
 */
public class RuleSessionController extends DefaultController {

    public RuleSessionController(String apiVersion, String kind) {
        super(apiVersion, kind);
    }

    public Resource createResource(Resource resource) throws Exception {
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
