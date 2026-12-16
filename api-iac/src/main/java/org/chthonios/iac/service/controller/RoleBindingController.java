package org.chthonios.iac.service.controller;


import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.rbac.RoleBinding;
import org.chthonios.iac.model.rbac.RoleBindingSpec;
import org.chthonios.iac.service.ResourceLocalCache;
import org.apache.commons.lang3.StringUtils;

/**
 * Decorator controller for the {@code RoleBinding} resource kind.
 *
 * <p>Disallows update and patch operations (role bindings are immutable — delete and re-create
 * is the supported workflow). On create, registers the binding in {@link ResourceLocalCache}
 * and cross-references it against the bound role. On delete, evicts the binding from the cache.</p>
 *
 * @since 1.0.0
 */
public class RoleBindingController extends DelegatingController {

    protected ResourceLocalCache resourceLocalCache;

    public RoleBindingController(ResourceController delegate, ResourceLocalCache resourceLocalCache) {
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
        validateRoleBinding((RoleBinding)resource);
        return resource;
    }

    private void validateRoleBinding(RoleBinding roleBinding) throws Exception {
        for (var subject : roleBinding.getSpec().getSubjects()) {
            if (!RoleBindingSpec.validSubject(subject)) {
                throw new BadRequestException("Invalid RoleBinding subject: " + subject);
            }
        }
        if (StringUtils.isEmpty(roleBinding.getMetadata().getNamespace())) {
            if (resourceLocalCache.getRole(roleBinding.getSpec().getRoleRef().getName()) == null) {
                throw new BadRequestException(String.format("RoleBinding %s failed: attempting to reference role %s that does not exist.",
                        roleBinding.getMetadata().getName(),
                        roleBinding.getSpec().getRoleRef().getName()));
            }
        } else {
            if (resourceLocalCache.getRole(roleBinding.getMetadata().getNamespace(),roleBinding.getSpec().getRoleRef().getName()) == null){
                throw new BadRequestException(String.format("RoleBinding %s.%s failed: attempting to reference role %s that does not exist.",
                        roleBinding.getMetadata().getName(),
                        roleBinding.getMetadata().getNamespace(),
                        roleBinding.getSpec().getRoleRef().getName()));
            }
        }
    }
}
