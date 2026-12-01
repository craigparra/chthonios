package org.chthonios.iac.service.operator;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLFactory;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.Route;
import org.chthonios.iac.bus.watcher.AbstractResourceEventWatcher;
import org.chthonios.iac.service.ResourceRepository;
import org.apache.camel.CamelContext;
import org.apache.camel.spi.RoutesLoader;
import org.apache.camel.spring.boot.SpringBootCamelContext;
import org.apache.camel.support.ResourceHelper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import static org.chthonios.core.conf.Properties.IAC_OPERATOR_ROUTE_ID;

@Component
/**
 * Event watcher operator that dynamically adds and removes Camel routes when Route resources change.
 *
 * <p>Extends the abstract watcher infrastructure to consume IAC resource events from the
 * JMS event topic and update the appropriate in-memory cache or trigger side effects.</p>
 *
 * @since 1.0.0
 */
public class RouteOperator extends AbstractResourceEventWatcher {

    private final Logger logger = LoggerFactory.getLogger(RouteOperator.class);

    private final ResourceRepository resourceRepository;
    private final CamelContext camelContext;
    private final YAMLFactory yamlFactory;

    public RouteOperator(ResourceRepository resourceRepository, CamelContext camelContext, YAMLFactory yamlFactory) {
        this.resourceRepository = resourceRepository;
        this.camelContext = camelContext;
        this.yamlFactory = yamlFactory;
    }

    @Value(IAC_OPERATOR_ROUTE_ID)
    protected String watcherId;

    public String getWatcherId() {
        return watcherId;
    }

    public String getApiVersion() {
        return "iac.chthonios.org/v1";
    }

    public String getKind() {
        return "Route";
    }

    @Override
    protected boolean filterVerb(String verb){
        return switch (verb) {
            case "create", "update","delete" -> true; // allow event;
            default -> false;
        };
    }

    @Override
    public Resource createResource(Resource resource) throws Exception {
        if (routeDoesNotExist((Route) resource)) addRoute ((Route) resource);
        return resource;
    }

    public Resource updateResource(Resource resource) throws Exception {
        if (routeExists((Route) resource)) removeRoute ((Route) resource);
        addRoute ((Route) resource);
        return resource;
    }

    @Override
    public Resource deleteResource(Resource resource) throws Exception {
        if (routeExists((Route) resource)) removeRoute ((Route) resource);
        return resource;
    }

    public boolean routeDoesNotExist(Route resource) throws Exception {
        return !routeExists(resource) ;
    }

    public boolean routeExists(Route resource) throws Exception {
        return (camelContext).getRoute(resource.getSpec().getId()) != null ;
    }

    public void addRoute(Route resource) throws Exception {
        try {
            RoutesLoader loader = camelContext.getCamelContextExtension().getContextPlugin(RoutesLoader.class);
            if (resource.getSpec().getDefinition() instanceof String) {
                var route = ResourceHelper.fromString("any." + resource.getSpec().getDsl(), resource.getSpec().getDefinition().toString());
                loader.loadRoutes(route);
            } else {
                var om = new ObjectMapper(yamlFactory);
                var yaml = om.writeValueAsString(resource.getSpec().getDefinition());
                var route = ResourceHelper.fromString("file." + resource.getSpec().getDsl(), yaml);
                loader.loadRoutes(route);
            }
            logger.info("Added route: {}", resource.getSpec().getId());
        } catch (Exception e) {
            logger.error(e.getMessage());
            throw e;
        }
    }

    public void removeRoute(Route route) throws Exception {
        try {
            ((SpringBootCamelContext) camelContext).stopRoute(route.getSpec().getId());
            Thread.sleep(100);
            int maxAttempts = 10;
            int attempts = 0;
            while (!camelContext.removeRoute(route.getSpec().getId()) && attempts < maxAttempts){
                Thread.sleep(100);
                attempts++;
            }
            logger.info("Removed route: {}", route.getSpec().getId());
        } catch (Exception e) {
            logger.error(e.getMessage());
            throw e;
        }
    }

    @EventListener
    public void onApplicationEvent(ContextRefreshedEvent event) throws Exception {
        loadRoutes();
    }

    private void loadRoutes() throws Exception {
        var routes = resourceRepository.queryKindredResources(Route.class);
        for (var route : routes) {
            try {
                createResource(route);
            } catch (Exception e) {
                logger.error("Error loading route: {}.{}", route.getMetadata().getName(), route.getMetadata().getNamespace());
            }
        }
    }
}
