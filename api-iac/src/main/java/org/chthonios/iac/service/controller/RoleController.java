package org.chthonios.iac.service.controller;

import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.ResourceRule;
import org.chthonios.iac.service.ResourceRegistry;
import org.chthonios.iac.service.scope.RepositoryParticipation;
import org.chthonios.iac.model.rbac.Role;
import org.apache.commons.lang3.ObjectUtils;
import org.apache.commons.lang3.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Decorator controller for the {@code Role} resource kind.
 *
 * <p>On create, validates that all resource kinds referenced in the role's rules are known
 * (resolvable via {@link ResourceRegistry}). On delete,
 * checks that no {@code RoleBinding} references this role before allowing deletion.</p>
 *
 * @since 1.0.0
 */
public class RoleController extends DelegatingController implements ResourceController {

    private final ResourceRegistry resourceRegistry;

    public RoleController(ResourceController delegate, ResourceRegistry resourceRegistry) {
        super(delegate);
        this.resourceRegistry = resourceRegistry;
    }

    public Resource patchResource( String namespace, String name, Object spec) throws Exception {
        throw new BadRequestException(String.format("Update not supported for %s/%s", getApiVersion(), getKind()));
    }

    public Object execute(String namespace, String name, String verb, Object context) throws Exception {
        var execute = (StringUtils.isEmpty(verb)) ? verb : verb.substring(0, 1).toUpperCase() + verb.substring(1);
        throw new BadRequestException(String.format("%s not supported for %s/%s", execute, getApiVersion(), getKind()));
    }

    protected Resource beforeCreate(Resource resource) throws Exception {
        validateRole((Role)resource);
        return resource;
    }

    protected Resource beforeUpdate(Resource resource) throws Exception {
        validateRole((Role)resource);
        return resource;
    }

    protected void beforeDelete(String namespace, String name) throws Exception {
        var role = resourceRegistry.getResourceLocalCache().getRole(namespace, name);

        var roleBindingsKindXRefMap =  resourceRegistry.getResourceLocalCache().getRoleBindingsKindXRefMap();
        for (var rule : role.getSpec().getRules()) {
            for (var resource : rule.getResources()) {
                for (var apiGroup : rule.getApiGroups()) {
                    var ref = String.format("%s/%s", apiGroup, resourceRegistry.getCanonicalKind(resource));
                    if (ObjectUtils.isNotEmpty(roleBindingsKindXRefMap.get(ref))) {
                        final var rl = role;
                        if (roleBindingsKindXRefMap.get(ref).stream().anyMatch(r -> Objects.equals(rl.getMetadata().getNamespace(), r.getMetadata().getNamespace()) && Objects.equals(rl.getMetadata().getName(), r.getMetadata().getName()))) {
                            if (StringUtils.isEmpty(role.getMetadata().getNamespace())){
                                throw new BadRequestException(String.format("Role %s deletion failed: at least one RoleBinding reference exists.",
                                        role.getMetadata().getName()));
                            }
                            throw new BadRequestException(String.format("Role %s.%s deletion failed: at least one RoleBinding reference exists.",
                                    role.getMetadata().getName(),
                                    role.getMetadata().getNamespace()));
                        }
                    }
                }
            }
        }
    }

    private void validateRole(Role role) throws Exception {
        for (ResourceRule rule : role.getSpec().getRules()){
            for (String resource : rule.getResources()) {
                if (!"*".equals(resource)) {
                    var ckind = resourceRegistry.getCanonicalKind(resource);
                    // The kind must exist in one of the rule's API groups: a kind may be defined in several
                    // (for example Statement), so it can't be resolved from its name alone.
                    var candidates = new ArrayList<String>();
                    for (var apiVersion : resourceRegistry.getApiVersions(ckind)) {
                        if (inApiGroups(apiVersion, rule.getApiGroups()) && kindExists(apiVersion, ckind)) {
                            candidates.add(apiVersion);
                        }
                    }
                    if (candidates.isEmpty()) {
                        throw new BadRequestException(String.format("Role %s%s failed: attempting to reference kind %s that does not exist in apiGroups %s.",
                                role.getMetadata().getName(),
                                StringUtils.isEmpty(role.getMetadata().getNamespace()) ? "" : "." + role.getMetadata().getNamespace(),
                                resource,
                                rule.getApiGroups()));
                    }

                    for (String verb : rule.getVerbs()) {
                        BadRequestException unsupported = null;
                        var supported = false;
                        for (var apiVersion : candidates) {
                            try {
                                if (!RepositoryParticipation.internalPermission(apiVersion, ckind, verb)) {
                                    resourceRegistry.confirmVerbSupported(apiVersion, ckind, verb);
                                }
                                supported = true;
                                break;
                            } catch (BadRequestException e) {
                                unsupported = e;
                            }
                        }
                        if (!supported) {
                            throw new BadRequestException(String.format("Role %s%s failed: %s.",
                                    role.getMetadata().getName(),
                                    StringUtils.isEmpty(role.getMetadata().getNamespace()) ? "" : "." + role.getMetadata().getNamespace(),
                                    unsupported.getMessage()));
                        }
                    }
                }
            }
        }
    }

    /** Whether an API version belongs to one of a rule's API groups ({@code *} matches any). */
    private static boolean inApiGroups(String apiVersion, List<String> apiGroups) {
        if (ObjectUtils.isEmpty(apiGroups)) return false;
        var group = apiVersion.contains("/") ? apiVersion.substring(0, apiVersion.lastIndexOf("/")) : "";
        return apiGroups.stream().anyMatch(g -> "*".equals(g) || group.equalsIgnoreCase(g));
    }

    /** Whether a kind is a built-in resource or has a CustomResourceDefinition in an API version. */
    private boolean kindExists(String apiVersion, String kind) throws Exception {
        try {
            resourceRegistry.getResourceType(apiVersion, kind);
            return true;
        } catch (BadRequestException e) {
            return false;
        }
    }
}
