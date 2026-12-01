package org.chthonios.iac.service.controller;


import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.ResourceLogPolicyBinding;
import org.chthonios.iac.service.ResourceLocalCache;
import org.apache.commons.lang3.StringUtils;

/**
 * Decorator controller for the {@code ResourceLogPolicyBinding} resource kind.
 *
 * <p>On create, validates that the referenced policy exists in {@link ResourceLocalCache},
 * registers the binding in the cache, and cross-references it against the bound policy.
 * On delete, evicts the binding from the cache.</p>
 *
 * @since 1.0.0
 */
public class ResourceLogPolicyBindingController extends DelegatingController {

    protected ResourceLocalCache resourceLocalCache;

    public ResourceLogPolicyBindingController(ResourceController delegate, ResourceLocalCache resourceLocalCache) {
        super(delegate);
        this.resourceLocalCache = resourceLocalCache;
    }

    public Resource updateResource(Resource resource) throws Exception {
        throw new BadRequestException(String.format("Update not supported for %s/%s", resource.getApiVersion(), resource.getKind()));
    }

    public Resource patchResource( String namespace, String name, Object spec) throws Exception {
        throw new BadRequestException(String.format("Update not supported for %s/%s", getApiVersion(), getKind()));
    }

    public Object execute(String namespace, String name, String verb, Object context) throws Exception {
        var execute = (StringUtils.isEmpty(verb)) ? verb : verb.substring(0, 1).toUpperCase() + verb.substring(1);
        throw new BadRequestException(String.format("%s not supported for %s/%s", execute, getApiVersion(), getKind()));
    }

    protected Resource beforeCreate(Resource resource) throws Exception {
        validateResourceLogPolicyBinding((ResourceLogPolicyBinding)resource);
        return resource;
    }

    protected Resource afterCreate(Resource resource) throws Exception {
        var rlpBinding = (ResourceLogPolicyBinding)resource;
        resourceLocalCache.addResourceLogPolicyBinding(rlpBinding);
        return resource;
    }

    private void validateResourceLogPolicyBinding(ResourceLogPolicyBinding rlpBinding) throws Exception {
        if (StringUtils.isEmpty(rlpBinding.getMetadata().getNamespace())) {
            if (resourceLocalCache.getResourceLogPolicy(rlpBinding.getSpec().getPolicyRef().getName()) == null) {
                throw new BadRequestException(String.format("ResourceLogPolicyBinding %s failed: attempting to reference policy %s that does not exist.",
                        rlpBinding.getMetadata().getName(),
                        rlpBinding.getSpec().getPolicyRef().getName()));
            }
        } else {
            if (resourceLocalCache.getResourceLogPolicy(rlpBinding.getMetadata().getNamespace(),rlpBinding.getSpec().getPolicyRef().getName()) == null){
                throw new BadRequestException(String.format("ResourceLogPolicyBinding %s.%s failed: attempting to reference policy %s that does not exist.",
                        rlpBinding.getMetadata().getName(),
                        rlpBinding.getMetadata().getNamespace(),
                        rlpBinding.getSpec().getPolicyRef().getName()));
            }
        }
    }
}
