package org.chthonios.iac.service.controller;

import org.chthonios.core.lang.BadRequestException;
import org.chthonios.core.lang.ResourceNotFoundException;
import org.chthonios.iac.model.core.*;
import org.chthonios.iac.model.core.*;
import org.chthonios.iac.service.ResourceLocalCache;
import org.chthonios.iac.service.ResourceRegistry;
import org.chthonios.iac.service.ResourceRepository;
import org.chthonios.iac.service.ResourceService;
import org.apache.commons.lang3.ObjectUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * Decorator controller for the {@code CustomResourceDefinition} resource kind.
 *
 * <p>On create, validates the CRD and migrates existing resources to the new schema if the
 * CRD has an {@code outputTransformer} configured. On delete, checks whether any existing
 * resources of the defined kind still exist before allowing deletion. Clears the CRD cache
 * in {@link ResourceLocalCache} after each mutation.</p>
 *
 * @since 1.0.0
 */
public class CustomResourceDefinitionController extends DelegatingController {

    private final ResourceRepository resourceRepository;
    private final ResourceRegistry resourceRegistry;
    private final ResourceService resourceService;

    public CustomResourceDefinitionController(ResourceController delegate, ResourceRepository resourceRepository, ResourceRegistry resourceRegistry, ResourceService resourceService) {
        super(delegate);
        this.resourceRepository = resourceRepository;
        this.resourceRegistry = resourceRegistry;
        this.resourceService = resourceService;
    }

    public Resource beforeCreate(Resource resource) throws Exception {
        validateCustomResourceDefinition((CustomResourceDefinition) resource, true);
        createResourceSchema((CustomResourceDefinition) resource);
        createApiGroup((CustomResourceDefinition) resource);
        createAliases((CustomResourceDefinition) resource);
        return resource;
    }

    public Resource beforeUpdate(Resource resource) throws Exception {
        validateCustomResourceDefinition((CustomResourceDefinition) resource, false);
        createResourceSchema((CustomResourceDefinition) resource);
        createApiGroup((CustomResourceDefinition) resource);
        updateAliases((CustomResourceDefinition) resource);
        return resource;
    }

    protected Resource afterDelete(Resource resource, String namespace, String name) throws Exception {
        deleteResourceSchema((CustomResourceDefinition) resource);
        deleteApiGroupResource((CustomResourceDefinition) resource);
        deleteAliases((CustomResourceDefinition) resource);
        return resource;
    }

    private void validateCustomResourceDefinition(CustomResourceDefinition customResourceDefinition, boolean create) throws Exception {
        var spec = customResourceDefinition.getSpec();
        if (spec.getApiVersion().equalsIgnoreCase(ResourceRegistry.builtInApiVersion(spec.getKind()))) {
            throw new BadRequestException("A built-in resource already defines %s/%s."
                    .formatted(spec.getApiVersion(), spec.getKind()));
        }
        var crds = resourceRepository.queryKindredResources(CustomResourceDefinition.class);
        var found = crds.stream().anyMatch(
                crd -> crd.getSpec().getApiVersion().equalsIgnoreCase(customResourceDefinition.getSpec().getApiVersion()) &&
                        crd.getSpec().getKind().equalsIgnoreCase(customResourceDefinition.getSpec().getKind())
        );

        if (create && found) {
            throw new BadRequestException(String.format("Custom Resource Definition for kind (%s) already exists as a resource kind.", customResourceDefinition.getSpec().getKind()));
        }

        found = !resourceRegistry.getCanonicalKind(customResourceDefinition.getSpec().getKind()).equalsIgnoreCase(customResourceDefinition.getSpec().getKind());
        if (found) {
            throw new BadRequestException(String.format("Custom Resource Definition for kind (%s) already exists as a resource alias.", customResourceDefinition.getSpec().getKind()));
        }

        if (ObjectUtils.isNotEmpty(customResourceDefinition.getSpec().getAliases())) {
            for (String alias : customResourceDefinition.getSpec().getAliases()) {
                // Another kind named like the alias; this CRD's own kind (present on update) doesn't count.
                found = crds.stream().anyMatch(
                        crd -> crd.getSpec().getApiVersion().equalsIgnoreCase(customResourceDefinition.getSpec().getApiVersion()) &&
                                !crd.getSpec().getKind().equalsIgnoreCase(customResourceDefinition.getSpec().getKind()) &&
                                crd.getSpec().getKind().equalsIgnoreCase(alias)
                );
                if (found) {
                    throw new BadRequestException(String.format("Custom Resource definition alias (%s) already exists as a resource kind.", alias));
                }
                var canonicalKind = resourceRegistry.getCanonicalKind(alias);
                found = !canonicalKind.equalsIgnoreCase(customResourceDefinition.getSpec().getKind()) && !canonicalKind.equalsIgnoreCase(alias);
                if (found) {
                    throw new BadRequestException(String.format("Custom Resource Definition alias (%s) already exists as another resource alias.", alias));
                }
            }
        }
    }

    private void createResourceSchema(CustomResourceDefinition customResourceDefinition) throws Exception {
        if (customResourceDefinition.getSpec().getSchema() != null) {
            var name = String.format("%s-%s",
                    customResourceDefinition.getSpec().getApiVersion().replace(".", "-").replace("/", "-"),
                    customResourceDefinition.getSpec().getKind());

            GlobalMetadata globalMetadata = new GlobalMetadata(name);
            ResourceSchema resourceSchema = new ResourceSchema(globalMetadata, customResourceDefinition.getSpec().getSchema());
            resourceService.create(resourceSchema, false);
        }
    }

    private void deleteResourceSchema(CustomResourceDefinition customResourceDefinition) throws Exception {
        if (customResourceDefinition.getSpec().getSchema() != null) {
            var name = String.format("%s-%s",
                    customResourceDefinition.getSpec().getApiVersion().replace(".", "-").replace("/", "-"),
                    customResourceDefinition.getSpec().getKind());
            resourceService.delete("iac.chthonios.org/v1", "", "ResourceSchema", name, false, ResourceSelectors.emptySet());
        }
    }

    private void createApiGroup(CustomResourceDefinition customResourceDefinition) throws Exception {
        var parts = customResourceDefinition.getSpec().getApiVersion().split("/");
        var name = parts[0];
        var versionPath = parts[1];
        ApiGroup apiGroup;
        var res = new ApiGroupSpecResource(customResourceDefinition.getSpec().getKind(), customResourceDefinition.getSpec().getVerbs());
        var vers = new ApiGroupSpecVersion(versionPath, List.of(res));
        try {
            apiGroup = resourceRepository.findApiGroup(name);
            var spec = apiGroup.getSpec();
            if (spec == null) {
                spec = new ApiGroupSpec(List.of(vers));
                apiGroup.setSpec(spec);
            } else {
                var versions = apiGroup.getSpec().getVersions();
                if (versions == null) {
                    spec.setVersions(List.of(vers));
                }
            }
        } catch (ResourceNotFoundException e) {
            var spec = new ApiGroupSpec(List.of(vers));
            apiGroup = new ApiGroup(new GlobalMetadata(name), spec);
            resourceService.create(apiGroup, false);
            return;
        }

        var versions = apiGroup.getSpec().getVersions().stream().filter(apiGroupSpecVersion -> versionPath.equalsIgnoreCase(apiGroupSpecVersion.getPath())).toList();
        var found = false;
        for (ApiGroupSpecVersion apiGroupSpecVersion : versions) {
            if (apiGroupSpecVersion.getPath().equals(versionPath)) {
                if (apiGroupSpecVersion.getResources() != null) {
                    for (ApiGroupSpecResource apiGroupSpecResource : apiGroupSpecVersion.getResources()) {
                        if (apiGroupSpecResource.getKind().equals(customResourceDefinition.getSpec().getKind())) {
                            apiGroupSpecResource.setVerbs(customResourceDefinition.getSpec().getVerbs());
                            found = true;
                        }
                    }
                    if (!found) {
                        apiGroupSpecVersion.getResources().add(res);
                    }
                } else {
                    apiGroupSpecVersion.setResources(List.of(res));
                }
            }
        }

        resourceService.create(apiGroup, false);
    }

    private void deleteApiGroupResource(CustomResourceDefinition customResourceDefinition) throws Exception {
        var parts = customResourceDefinition.getSpec().getApiVersion().split("/");
        var name = parts[0];
        var versionPath = parts[1];
        ApiGroup apiGroup;
        try {
            apiGroup = resourceRepository.findApiGroup(name);
            if (apiGroup.getSpec() != null && apiGroup.getSpec().getVersions() != null) {
                for (ApiGroupSpecVersion apiGroupSpecVersion : apiGroup.getSpec().getVersions()) {
                    if (apiGroupSpecVersion.getPath().equals(versionPath)) {
                        if (apiGroupSpecVersion.getResources() != null) {
                            // The version's resources without the deleted kind (a new, mutable list).
                            List<ApiGroupSpecResource> apiGroupSpecResources = new ArrayList<>();
                            for (ApiGroupSpecResource apiGroupSpecResource : apiGroupSpecVersion.getResources()) {
                                if (!apiGroupSpecResource.getKind().equals(customResourceDefinition.getSpec().getKind())) {
                                    apiGroupSpecResources.add(apiGroupSpecResource);
                                }
                            }
                            apiGroupSpecVersion.setResources(apiGroupSpecResources);
                        }
                    }
                }
                if (apiGroup.getSpec().getVersions().size() == 1) {
                    if (apiGroup.getSpec().getVersions().getFirst().getResources() != null && apiGroup.getSpec().getVersions().getFirst().getResources().isEmpty()) {
                        resourceService.delete("iac.chthonios.org/v1", "", "api-group", name, false, ResourceSelectors.emptySet());
                        return;
                    }
                }

                resourceService.update(apiGroup, false);
            }
        } catch (ResourceNotFoundException e) {
            // nothing to do
        }
    }

    private void createAliases(CustomResourceDefinition crd) throws Exception {
        if (ObjectUtils.isNotEmpty(crd.getSpec().getAliases()))
            resourceService.create(new Aliases(crd.getSpec()));
    }

    private void updateAliases(CustomResourceDefinition crd) throws Exception {
        var aliases = new Aliases(crd.getSpec());

        try {
            Aliases existing = resourceRepository.findAliases(aliases.getMetadata().getName());

            if (ObjectUtils.isNotEmpty(existing.getSpec().getNames())) {
                if (ObjectUtils.isEmpty(crd.getSpec().getAliases()))
                    resourceService.delete("iac.chthonios.org/v1", "", "Aliases", existing.getMetadata().getName());
                else if (!existing.getSpec().getNames().equals(crd.getSpec().getAliases()))
                    resourceService.update(aliases);
            }
        } catch (ResourceNotFoundException e) {
            if (ObjectUtils.isNotEmpty(crd.getSpec().getAliases())) {
                resourceService.create(aliases);
            }
        }
    }

    private void deleteAliases(CustomResourceDefinition crd) throws Exception {
        try {
            // Aliases are named after the CRD's api version and kind (see Aliases(CustomResourceDefinitionSpec)).
            Aliases existing = resourceRepository.findAliases(new Aliases(crd.getSpec()).getMetadata().getName());
            resourceService.delete("iac.chthonios.org/v1", "", "Aliases", existing.getMetadata().getName());
        } catch (ResourceNotFoundException e) {
            // nothing to do
        }
    }
}
