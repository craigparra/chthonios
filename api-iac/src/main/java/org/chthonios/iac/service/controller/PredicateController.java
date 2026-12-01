package org.chthonios.iac.service.controller;

import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.model.core.Expression;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.bus.PredicateRoutes;
import org.chthonios.iac.service.ResourceRepository;
import org.springframework.beans.factory.annotation.Value;

import static org.chthonios.core.conf.Properties.IAC_KNATIVE_PRODUCER_SOURCE;

/**
 * Controller for the {@code Predicate} resource kind that evaluates multi-language boolean predicates.
 *
 * <p>Delegates create/update/delete to the standard store-and-forward chain. Supports
 * {@code execute} verb by evaluating the predicate expression stored in the resource spec
 * against a provided context object using the {@link PredicateRoutes} engine.</p>
 *
 * @since 1.0.0
 */
public class PredicateController extends DefaultController {

    @Value(IAC_KNATIVE_PRODUCER_SOURCE)
    protected String cloudEventSource;

    private final ResourceRepository resourceRepository;
    private final PredicateRoutes predicateRoutes;

    public PredicateController(String apiVersion, String kind, ResourceRepository resourceRepository, PredicateRoutes predicateRoutes) {
        super(apiVersion, kind);
        this.resourceRepository = resourceRepository;
        this.predicateRoutes = predicateRoutes;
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

    public Object execute(String namespace, String name, String verb, Object context) throws Exception {
        if (context == null) throw new BadRequestException(String.format("Predicate cannot execute %s on null.", verb));

        var resource = (Expression) resourceRepository.queryResource(this.getApiVersion(), this.getKind(), namespace, name);

        if (verb.equals("matches")) {
            return this.predicateRoutes.matches(resource.getSpec().getLang(), resource.getSpec().getExpression(), context);
        }
        return super.execute(namespace, name, verb, context);
    }
}
