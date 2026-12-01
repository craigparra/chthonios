package org.chthonios.iac.service.operator;

import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.ResourceLogPolicyBinding;
import org.chthonios.iac.bus.watcher.AbstractResourceEventWatcher;
import org.chthonios.iac.service.ResourceLocalCache;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import static org.chthonios.core.conf.Properties.IAC_OPERATOR_RESOURCE_LOG_POLICY_BINDING_ID;

@Component
/**
 * Event watcher operator that keeps the resource log policy binding cache in sync when ResourceLogPolicyBinding resources change.
 *
 * <p>Extends the abstract watcher infrastructure to consume IAC resource events from the
 * JMS event topic and update the appropriate in-memory cache or trigger side effects.</p>
 *
 * @since 1.0.0
 */
public class ResourceLogPolicyBindingOperator extends AbstractResourceEventWatcher {

    private final ResourceLocalCache resourceLocalCache;

    public ResourceLogPolicyBindingOperator(ResourceLocalCache resourceLocalCache) {
        this.resourceLocalCache = resourceLocalCache;
    }

    @Value(IAC_OPERATOR_RESOURCE_LOG_POLICY_BINDING_ID)
    private String watcherId;

    public String getWatcherId() {
        return watcherId;
    }

    public String getApiVersion() {
        return "iac.chthonios.org/v1";
    }

    public String getKind() {
        return "ResourceLogPolicyBinding";
    }

    @Override
    protected boolean filterVerb(String verb){
        return switch (verb) {
            case "create", "delete" -> true; // allow event;
            default -> false;
        };
    }

    public Resource createResource(Resource resource) throws Exception {
        var resourceLogPolicyBinding = (ResourceLogPolicyBinding)resource;
        resourceLocalCache.addResourceLogPolicyBinding(resourceLogPolicyBinding);
        if (StringUtils.isEmpty(resourceLogPolicyBinding.getMetadata().getNamespace())) {
            var resourceLogPolicy = resourceLocalCache.getResourceLogPolicy(resourceLogPolicyBinding.getMetadata().getName());
            resourceLocalCache.addPolicyToResourcePolicyBindingsKindXRefMap(resourceLogPolicy,resourceLogPolicyBinding);
        } else {
            var resourceLogPolicy = resourceLocalCache.getResourceLogPolicy(resourceLogPolicyBinding.getMetadata().getNamespace(), resourceLogPolicyBinding.getMetadata().getName());
            resourceLocalCache.addPolicyToResourcePolicyBindingsKindXRefMap(resourceLogPolicy,resourceLogPolicyBinding);
        }
        return resource;
    }

    public Resource deleteResource(Resource resource) throws Exception {
        resourceLocalCache.removeResourceLogPolicyBinding((ResourceLogPolicyBinding)resource);
        resourceLocalCache.clearResourceLogPolicyBindingXrefCaches();
        return resource;
    }
}
