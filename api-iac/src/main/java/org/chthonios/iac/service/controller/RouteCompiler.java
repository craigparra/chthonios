package org.chthonios.iac.service.controller;

import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.Route;
import org.chthonios.iac.service.operator.RouteOperator;

/**
 * Decorator controller that compiles a {@link Route}
 * resource's DSL before delegating create and update operations.
 *
 * <p>Validates that the route DSL can be parsed and loaded into the Camel context,
 * throwing {@link org.chthonios.core.lang.BadRequestException} for compilation errors.</p>
 *
 * @since 1.0.0
 */
public class RouteCompiler extends DelegatingController {

    private final RouteOperator routeOperator;

    public RouteCompiler(ResourceController delegate, RouteOperator routeOperator) {
        super(delegate);
        this.routeOperator = routeOperator;
    }

    protected Resource beforeCreate(Resource resource) throws Exception {
        try {
            routeOperator.addRoute((Route) resource);
        } catch (Exception e) {
            throw new BadRequestException(String.format("Failed to create route, error is:\n%s",e.getMessage()));
        }
        return resource;
    }

    protected Resource beforeUpdate(Resource resource) throws Exception {
        var original = delegate.getResource(resource.getMetadata().getNamespace(),resource.getMetadata().getName());
        try {
            if (routeOperator.routeExists((Route) resource)) routeOperator.removeRoute ((Route) resource);
            routeOperator.addRoute ((Route) resource);
        } catch (Exception e ){
            if (routeOperator.routeExists((Route) resource)) routeOperator.removeRoute ((Route) resource);
            routeOperator.addRoute ((Route) original);
            throw new BadRequestException(String.format("Failed to update route, error is:\n%s",e.getMessage()));
        }
        return resource;
    }

    protected void beforeDelete(String namespace, String name) throws Exception {
        routeOperator.removeRoute((Route) delegate.getResource(namespace, name));
    }
}
