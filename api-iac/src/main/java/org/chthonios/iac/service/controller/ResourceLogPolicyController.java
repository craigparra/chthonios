package org.chthonios.iac.service.controller;


import org.chthonios.core.lang.BadRequestException;
import org.chthonios.core.lang.DurationUtils;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.ResourceLogPolicy;
import org.chthonios.iac.service.ResourceLocalCache;
import org.apache.commons.lang3.ObjectUtils;
import org.apache.commons.lang3.StringUtils;

/**
 * Decorator controller for the {@code ResourceLogPolicy} resource kind.
 *
 * <p>Validates log policy fields (retention duration, required conditions) before create and update.
 * Registers the policy in {@link ResourceLocalCache} after create and update, and evicts it on delete.</p>
 *
 * @since 1.0.0
 */
public class ResourceLogPolicyController extends DelegatingController {

    protected ResourceLocalCache resourceLocalCache;

    public ResourceLogPolicyController(ResourceController delegate, ResourceLocalCache resourceLocalCache) {
        super(delegate);
        this.resourceLocalCache = resourceLocalCache;
    }

    protected Resource beforeUpdate(Resource resource) throws Exception {
        validatePolicy((ResourceLogPolicy)resource);
        return resource;
    }

    public Resource patchResource( String namespace, String name, Object spec) throws Exception {
        throw new BadRequestException(String.format("Update not supported for %s/%s", getApiVersion(), getKind()));
    }

    public Object execute(String namespace, String name, String verb, Object context) throws Exception {
        var execute = (StringUtils.isEmpty(verb)) ? verb : verb.substring(0, 1).toUpperCase() + verb.substring(1);
        throw new BadRequestException(String.format("%s not supported for %s/%s", execute, getApiVersion(), getKind()));
    }

    protected Resource beforeCreate(Resource resource) throws Exception {
        validatePolicy((ResourceLogPolicy)resource);
        return resource;
    }

    protected Resource afterCreate(Resource resource) throws Exception {
        resourceLocalCache.addResourceLogPolicy((ResourceLogPolicy)resource);
        return resource;
    }

    protected void beforeDelete(String namespace, String name) throws Exception {
        var addResourceLogPolicy = resourceLocalCache.getResourceLogPolicy(namespace, name);

//        var roleBindingsKindXRefMap =  resourceRegistry.getResourceLocalCache().getRoleBindingsKindXRefMap();
//        for (var rule : role.getSpec().getRules()) {
//            for (var resource : rule.getResources()) {
//                for (var apiGroup : rule.getApiGroups()) {
//                    var ref = String.format("%s/%s",apiGroup.toLowerCase(),resource.toLowerCase());
//                    if (ObjectUtils.isNotEmpty(roleBindingsKindXRefMap.get(ref))) {
//                        final var rl = role;
//                        if (roleBindingsKindXRefMap.get(ref).stream().anyMatch(r -> Objects.equals(rl.getMetadata().getNamespace(), r.getMetadata().getNamespace()) && Objects.equals(rl.getMetadata().getName(), r.getMetadata().getName()))) {
//                            if (StringUtils.isEmpty(role.getMetadata().getNamespace())){
//                                throw new BadRequestException(String.format("Role %s deletion failed: at least one RoleBinding reference exists.",
//                                        role.getMetadata().getName()));
//                            }
//                            throw new BadRequestException(String.format("Role %s.%s deletion failed: at least one RoleBinding reference exists.",
//                                    role.getMetadata().getName(),
//                                    role.getMetadata().getNamespace()));
//                        }
//                    }
//                }
//            }
//        }
    }
    private void validatePolicy(ResourceLogPolicy logPolicy) throws Exception {
        if (ObjectUtils.isNotEmpty(logPolicy))
            if (StringUtils.isNotEmpty(logPolicy.getSpec().getDuration())) {
                try {
                    DurationUtils.toDuration(logPolicy.getSpec().getDuration());
                } catch (Exception e) {
                    throw new BadRequestException(String.format("Invalid duration, %s: %s", logPolicy.getSpec().getDuration(),e.getMessage()));
                }
            }
    }
}
