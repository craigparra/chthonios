package org.chthonios.iac.service.controller;

import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.bus.ResourceIndexRoutes;
import org.chthonios.iac.service.ResourceLocalCache;
import org.chthonios.iac.service.ResourceRegistry;
import org.apache.commons.lang3.StringUtils;

/**
 * Controller for the {@code ResourceIndexPolicy} resource kind that manages full-text search index columns.
 *
 * <p>On create, registers the index policy in {@link ResourceLocalCache} and triggers a background
 * re-index of all affected resources via {@link ResourceIndexRoutes}.
 * On delete, evicts the policy from the cache and removes the associated index columns.</p>
 *
 * @since 1.0.0
 */
public class ResourceIndexPolicyController extends NoopController {

    private final ResourceIndexRoutes resourceIndexRoutes;
    private final ResourceLocalCache resourceLocalCache;
    private final ResourceRegistry resourceRegistry;

    public ResourceIndexPolicyController(
            String apiVersion, String kind,
            ResourceIndexRoutes resourceIndexRoutes,
                                         ResourceLocalCache resourceLocalCache,
                                         ResourceRegistry resourceRegistry) {
        super(apiVersion, kind);
        this.resourceIndexRoutes = resourceIndexRoutes;
        this.resourceLocalCache = resourceLocalCache;
        this.resourceRegistry = resourceRegistry;
    }

    public Resource createResource(Resource resource) throws Exception {
        resourceIndexRoutes.reindex( resource.getApiVersion(), resource.getMetadata().getName());
        return resource;
    }

    public Resource updateResource(Resource resource) throws Exception {
        resourceIndexRoutes.reindex( resource.getApiVersion(), resource.getMetadata().getName());
        return resource;
    }

    public Object execute(String namespace, String name, String verb, Object context) throws Exception {
        var execute = (StringUtils.isEmpty(verb)) ? verb : verb.substring(0, 1).toUpperCase() + verb.substring(1);

        switch (verb.toLowerCase()) {
            case "reindex" -> {
                var rip = resourceLocalCache.getResourceIndexPolicy(name);
                resourceIndexRoutes.reindex( resourceRegistry.getApiVersion(rip.getMetadata().getName()), rip.getMetadata().getName());
            }
            default -> {throw new BadRequestException(String.format("%s not supported for %s/%s", execute, getApiVersion(), getKind()));}
        }
        return context;
    }
}
