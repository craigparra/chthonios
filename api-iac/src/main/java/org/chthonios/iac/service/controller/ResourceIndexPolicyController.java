package org.chthonios.iac.service.controller;

import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.ResourceIndexPolicy;
import org.chthonios.iac.bus.ResourceIndexRoutes;
import org.chthonios.iac.service.ResourceLocalCache;
import org.chthonios.iac.service.ResourceRegistry;
import org.apache.commons.lang3.StringUtils;
import org.chthonios.iac.service.scope.RepositoryParticipation;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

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
        reindex(resource);
        return resource;
    }

    public Resource updateResource(Resource resource) throws Exception {
        reindex(resource);
        return resource;
    }

    /**
     * Re-indexes the resources a policy applies to: its {@code spec.apiVersion} (default
     * {@code iac.chthonios.org/v1}) and kind (its name, without the qualified prefix when it's the long form).
     * Kinds are stored in lower case.
     */
    private void reindex(Resource resource) throws Exception {
        if (resource instanceof ResourceIndexPolicy rip) {
            if (rip.getSpec() != null) rip.getSpec().validateExpansions();
            schedule(resource, ResourceLocalCache.indexedApiVersion(rip), ResourceLocalCache.indexedKind(rip).toLowerCase());
        } else {
            schedule(resource, ResourceLocalCache.DEFAULT_INDEX_POLICY_API_VERSION, resource.getMetadata().getName().toLowerCase());
        }
    }

    private void schedule(Resource resource, String version, String kind) throws Exception {
        if (RepositoryParticipation.deferIfCoordinated(() -> resourceIndexRoutes.reindex(version, kind))) return;
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            resourceLocalCache.onChange(resource, "update");
            resourceIndexRoutes.reindex(version, kind);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                resourceLocalCache.onChange(resource, "update");
                try {
                    resourceIndexRoutes.reindex(version, kind);
                } catch (Exception e) {
                    throw new IllegalStateException("Cannot schedule committed index change", e);
                }
            }
        });
    }

    public Object execute(String namespace, String name, String verb, Object context) throws Exception {
        var execute = (StringUtils.isEmpty(verb)) ? verb : verb.substring(0, 1).toUpperCase() + verb.substring(1);

        switch (verb.toLowerCase()) {
            case "reindex" -> {
                var rip = resourceLocalCache.getResourceIndexPolicy(name);
                if (rip == null) throw new BadRequestException(String.format("No ResourceIndexPolicy named %s.", name));
                reindex(rip);
            }
            default -> {throw new BadRequestException(String.format("%s not supported for %s/%s", execute, getApiVersion(), getKind()));}
        }
        return context;
    }
}
