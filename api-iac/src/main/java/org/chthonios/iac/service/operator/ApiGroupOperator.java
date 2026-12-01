package org.chthonios.iac.service.operator;

import org.chthonios.iac.model.core.ApiGroup;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.bus.watcher.AbstractResourceEventWatcher;
import org.chthonios.iac.service.ResourceLocalCache;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import static org.chthonios.core.conf.Properties.IAC_OPERATOR_APIGROUP_ID;

@Component
/**
 * Event watcher operator that keeps the API group cache in sync when ApiGroup resources change.
 *
 * <p>Extends the abstract watcher infrastructure to consume IAC resource events from the
 * JMS event topic and update the appropriate in-memory cache or trigger side effects.</p>
 *
 * @since 1.0.0
 */
public class ApiGroupOperator extends AbstractResourceEventWatcher {

    private final ResourceLocalCache resourceLocalCache;

    public ApiGroupOperator(ResourceLocalCache resourceLocalCache) {
        this.resourceLocalCache = resourceLocalCache;
    }

    @Value(IAC_OPERATOR_APIGROUP_ID)
    private String watcherId;

    public String getWatcherId() {
        return watcherId;
    }

    public String getApiVersion() {
        return "iac.chthonios.org/v1";
    }

    public String getKind() {
        return "ApiGroup";
    }

    @Override
    protected boolean filterVerb(String verb){
        return switch (verb) {
            case "create", "update", "delete" -> true; // allow event;
            default -> false;
        };
    }

    public Resource createResource(Resource resource) throws Exception {
        resourceLocalCache.addApiGroup((ApiGroup)resource);
        return resource;
    }

    public Resource updateResource(Resource resource) throws Exception {
        resourceLocalCache.addApiGroup((ApiGroup)resource);
        return resource;
    }

    public Resource deleteResource(Resource resource) throws Exception {
        resourceLocalCache.removeApiGroup((ApiGroup)resource);
        return resource;
    }
}
