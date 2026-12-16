package org.chthonios.iac.service.repository;

import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.model.core.*;
import org.chthonios.iac.model.rbac.Group;
import org.chthonios.iac.model.rbac.User;
import org.chthonios.iac.service.ResourceRegistry;
import org.chthonios.iac.service.ResourceRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

import static org.chthonios.core.conf.Components.*;

/**
 * Routes the built-in RBAC User and Group to LDAP. Custom resources with
 * the same kind names in other API groups are database-backed.
 *
 * @since 1.0.0
 */
@Component("resourceRepository")
@Primary
public class AggregatingResourceRepository implements ResourceRepository {

    private final ResourceRepository dbResourceRepository;
    private final ResourceRepository ldapResourceRepository;
    private final ResourceRegistry resourceRegistry;

    /**
     * Creates a new aggregating repository.
     *
     * @param dbResourceRepository   database-backed repository
     * @param ldapResourceRepository LDAP-backed repository
     * @param resourceRegistry       registry used to resolve API versions for routing
     */
    @Autowired
    public AggregatingResourceRepository(@Qualifier(IAC_REPOSITORY_DB) ResourceRepository dbResourceRepository,
                                         @Qualifier(IAC_REPOSITORY_LDAP) ResourceRepository ldapResourceRepository,
                                         ResourceRegistry resourceRegistry) {
        this.dbResourceRepository = dbResourceRepository;
        this.ldapResourceRepository = ldapResourceRepository;
        this.resourceRegistry = resourceRegistry;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public ResourceList queryKindredResources(String kind, int offset, int limit) throws Exception {
        return queryKindredResources(null, kind, ResourceSelectors.emptySet(), offset, limit);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public ResourceList queryKindredResources(String kind, ResourceSelectors selectors, int offset, int limit) throws Exception {
        return queryKindredResources(null, kind, selectors, offset, limit);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public ResourceList queryNamespaceResources(String apiVersion, String kind, String namespace, ResourceSelectors selectors, int offset, int limit) throws Exception {
        apiVersion = resolveVersion(apiVersion, kind);
        return selectListRepository(apiVersion, kind, selectors).queryNamespaceResources(apiVersion, kind, namespace, selectors, offset, limit);
    }

    /**
     * Queries resources in the given namespace by combining results from the database and Kubernetes repositories.
     *
     * @param namespace the target namespace
     * @param offset    the pagination offset
     * @param limit     the maximum number of results
     * @return the combined {@link ResourceList}
     * @throws Exception if either repository query fails
     */
    @Override
    public ResourceList queryNamespaceResources(String namespace, int offset, int limit) throws Exception {

        ResourceList dbResources = dbResourceRepository.queryNamespaceResources(Namespace.sqlise(namespace), offset, limit);
        // Preserve the repository's pagination metadata when it is the only result source.
        return dbResources != null ? dbResources : new ResourceList(new ResultListMetadata(), new ResourceListSpec(new ArrayList<>()));
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public ResourceList queryNamespaceSubResources(String namespace, ResourceSelectors selectors, int offset, int limit) throws Exception {

        return dbResourceRepository.queryNamespaceSubResources(Namespace.sqlise(namespace), selectors, offset, limit);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public List<Resource> queryNamespaceResources(String apiVersion, String kind, String namespace, ResourceSelectors selectors) throws Exception {
        apiVersion = resolveVersion(apiVersion, kind);
        return selectListRepository(apiVersion, kind, selectors).queryNamespaceResources(apiVersion, kind, namespace, selectors);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public List<ResourceMetadata> queryResourceNames(String apiVersion, String kind, List<String> namespaces) throws Exception {
        apiVersion = resolveVersion(apiVersion, kind);
        return selectRepository(apiVersion, kind).queryResourceNames(apiVersion, kind, namespaces);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Resource queryResource(String apiVersion, String kind, String namespace, String name) throws Exception {
        apiVersion = resolveVersion(apiVersion, kind);
        return selectRepository(apiVersion, kind).queryResource(apiVersion, kind, namespace, name);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public ResourceList queryKindredResourcesWithName(String kind, String name, ResourceSelectors selectors, int offset, int limit) throws Exception {
        return queryKindredResourcesWithName(null, kind, name, selectors, offset, limit);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public ResourceList queryKindredResources(String apiVersion, String kind, ResourceSelectors selectors, int offset, int limit) throws Exception {
        apiVersion = resolveVersion(apiVersion, kind);
        return selectListRepository(apiVersion, kind, selectors).queryKindredResources(apiVersion, kind, selectors, offset, limit);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public ResourceList queryKindredResourcesWithName(String apiVersion, String kind, String name, ResourceSelectors selectors, int offset, int limit) throws Exception {
        apiVersion = resolveVersion(apiVersion, kind);
        return selectListRepository(apiVersion, kind, selectors).queryKindredResourcesWithName(apiVersion, kind, name, selectors, offset, limit);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Resource moveResource(String apiVersion, String namespace, String kind, String name, String toNamespace, String toName) throws Exception {
        apiVersion = resolveVersion(apiVersion, kind);
        return selectRepository(apiVersion, kind).moveResource(apiVersion, namespace, kind, name, toNamespace, toName);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public ResourceList toResourceList(List<Resource> resources, int limit, int offset, int count) {
        return dbResourceRepository.toResourceList(resources,limit,offset,count);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public StoreResult storeUpdate(Resource resource) throws Exception {
        return selectRepository(resource).storeUpdate(resource);
    }

    @Override
    public Resource storeResource(Resource resource) throws Exception {
        return selectRepository(resource).storeResource(resource);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Resource storeResource(Resource resource, boolean checks) throws Exception {
        return selectRepository(resource).storeResource(resource, checks);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Resource deleteResource(String apiVersion, String kind, String namespace, String name) throws Exception {
        apiVersion = resolveVersion(apiVersion, kind);
        return selectRepository(apiVersion, kind).deleteResource(apiVersion, kind, namespace, name);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public ApiGroup findApiGroup(String name) throws Exception {
        return dbResourceRepository.findApiGroup(name);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Aliases findAliases(String name) throws Exception {
        return dbResourceRepository.findAliases(name);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public <T extends Resource> List<T> queryKindredResources(Class<T> clazz) throws Exception {
        var repository = clazz == User.class || clazz == Group.class ? ldapResourceRepository : dbResourceRepository;
        return repository.queryKindredResources(clazz);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public List<Resource> queryKindredResources(String kind, ResourceSelectors selectors) throws Exception {
        return queryKindredResources(null, kind, selectors);
    }

    @Override
    public List<Resource> queryKindredResources(String apiVersion, String kind, ResourceSelectors selectors) throws Exception {
        apiVersion = resolveVersion(apiVersion, kind);
        return selectListRepository(apiVersion, kind, selectors).queryKindredResources(apiVersion, kind, selectors);
    }

    /**
     * {@inheritDoc}
     */
    public ResourceList queryResourceLog(String apiVersion, String kind, String namespace, String name, Long start, Long end, Long from, Long to,ResourceSelectors selectors, int offset, int limit) throws Exception {
        return dbResourceRepository.queryResourceLog(resolveVersion(apiVersion, kind), kind, namespace, name, start, end, from, to, selectors, offset, limit);
    }

    private String resolveVersion(String apiVersion, String kind) throws Exception {
        return apiVersion == null || apiVersion.isEmpty() ? resourceRegistry.getApiVersion(kind) : apiVersion;
    }

    private ResourceRepository selectListRepository(String apiVersion, String kind, ResourceSelectors selectors) throws Exception {
        var repository = selectRepository(apiVersion, kind);
        if (selectors != null && selectors.getExpansion() != null && repository != dbResourceRepository) {
            throw new BadRequestException("expand requires a database-backed kind.");
        }
        return repository;
    }

    private ResourceRepository selectRepository(Resource resource) throws Exception {
        if (resource.getApiVersion() == null || resource.getApiVersion().isEmpty()) {
            resource.setApiVersion(resourceRegistry.getApiVersion(resource.getKind()));
        }
        return selectRepository(resource.getApiVersion(), resource.getKind());
    }

    private ResourceRepository selectRepository(String apiVersion, String kind) {
        boolean directory = "rbac.chthonios.org/v1".equalsIgnoreCase(apiVersion)
                && ("User".equalsIgnoreCase(kind) || "Group".equalsIgnoreCase(kind));
        return directory ? ldapResourceRepository : dbResourceRepository;
    }
}
