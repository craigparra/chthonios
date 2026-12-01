package org.chthonios.iac.service.controller;

import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.model.core.Expression;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.bus.ExpressionRoutes;
import org.chthonios.iac.service.ResourceRepository;
import org.springframework.beans.factory.annotation.Value;

import static org.chthonios.core.conf.Properties.IAC_KNATIVE_PRODUCER_SOURCE;


/**
 * Controller for the {@code Expression} resource kind that evaluates multi-language expressions.
 *
 * <p>Delegates create/update/delete to the standard store-and-forward chain. Supports
 * {@code execute} verb by evaluating the expression stored in the resource spec against
 * a provided context object using the {@link ExpressionRoutes} engine.</p>
 *
 * @since 1.0.0
 */
public class ExpressionController extends DefaultController {

    @Value(IAC_KNATIVE_PRODUCER_SOURCE)
    protected String cloudEventSource;

    private final ResourceRepository resourceRepository;
    private final ExpressionRoutes expressionRoutes;

    public ExpressionController(String apiVersion, String kind, ResourceRepository resourceRepository, ExpressionRoutes expressionRoutes) {
        super(apiVersion, kind);
        this.resourceRepository = resourceRepository;
        this.expressionRoutes = expressionRoutes;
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
        if (context == null) throw new BadRequestException(String.format("Expression cannot execute %s on null.", verb));

        var resource = (Expression) resourceRepository.queryResource(this.getApiVersion(), this.getKind(), namespace, name);

        if (verb.equals("evaluate")) {
            return this.expressionRoutes.evaluate(resource.getSpec().getLang(), resource.getSpec().getExpression(), context);
        }
        return super.execute(namespace, name, verb, context);
    }
}
