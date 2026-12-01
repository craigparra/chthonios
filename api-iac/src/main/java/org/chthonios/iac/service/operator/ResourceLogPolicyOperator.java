package org.chthonios.iac.service.operator;

import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.ResourceLogPolicy;
import org.chthonios.iac.bus.watcher.AbstractResourceEventWatcher;
import org.chthonios.iac.service.ResourceLocalCache;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import static org.chthonios.core.conf.Properties.IAC_OPERATOR_RESOURCE_LOG_POLICY_ID;

@Component
/**
 * Event watcher operator that keeps the resource log policy cache in sync when ResourceLogPolicy resources change.
 *
 * <p>Extends the abstract watcher infrastructure to consume IAC resource events from the
 * JMS event topic and update the appropriate in-memory cache or trigger side effects.</p>
 *
 * @since 1.0.0
 */
public class ResourceLogPolicyOperator extends AbstractResourceEventWatcher {

    private final ResourceLocalCache resourceLocalCache;

    public ResourceLogPolicyOperator(ResourceLocalCache resourceLocalCache) {
        this.resourceLocalCache = resourceLocalCache;
    }

    @Value(IAC_OPERATOR_RESOURCE_LOG_POLICY_ID)
    private String watcherId;

    public String getWatcherId() {
        return watcherId;
    }

    public String getApiVersion() {
        return "iac.chthonios.org/v1";
    }

    public String getKind() {
        return "ResourceLogPolicy";
    }

    @Override
    protected boolean filterVerb(String verb){
        return switch (verb) {
            case "create", "update", "delete" -> true; // allow event;
            default -> false;
        };
    }

    public Resource createResource(Resource resource) throws Exception {
        resourceLocalCache.addResourceLogPolicy((ResourceLogPolicy)resource);
        return resource;
    }

    public Resource updateResource(Resource resource) throws Exception {
        resourceLocalCache.addResourceLogPolicy((ResourceLogPolicy)resource);
        return resource;
    }

    public Resource deleteResource(Resource resource) throws Exception {
        resourceLocalCache.removeResourceLogPolicy((ResourceLogPolicy)resource);
        return resource;
    }
}
