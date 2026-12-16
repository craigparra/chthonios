package org.chthonios.iac.service.repository;

import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.model.core.*;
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
 * Primary {@link ResourceRepository} implementation that delegates to the appropriate
 * backing repository based on the resource kind.
 *
 * <p>Routes requests to the database repository for most kinds, to the Kubernetes repository
 * for Istio/networking kinds ({@code security.istio.io}, {@code networking.istio.io}),
 * and to the LDAP repository for {@code user} and {@code group} kinds.
 * Namespace-scoped queries combine results from the database and Kubernetes repositories.</p>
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
        return selectRepository(kind).queryKindredResources(kind, offset, limit);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public ResourceList queryKindredResources(String kind, ResourceSelectors selectors, int offset, int limit) throws Exception {
        return selectListRepository(kind, selectors).queryKindredResources(kind, selectors, offset, limit);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public ResourceList queryNamespaceResources(String apiVersion, String kind, String namespace, ResourceSelectors selectors, int offset, int limit) throws Exception {
        return selectListRepository(kind, selectors).queryNamespaceResources(apiVersion, kind, namespace, selectors, offset, limit);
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
        return selectRepository(kind).queryNamespaceResources(apiVersion, kind, namespace, selectors);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public List<ResourceMetadata> queryResourceNames(String apiVersion, String kind, List<String> namespaces) throws Exception {
        return selectRepository(kind).queryResourceNames(apiVersion, kind, namespaces);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Resource queryResource(String apiVersion, String kind, String namespace, String name) throws Exception {
        return selectRepository(kind).queryResource(apiVersion, kind, namespace, name);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public ResourceList queryKindredResourcesWithName(String kind, String name, ResourceSelectors selectors, int offset, int limit) throws Exception {
        return selectListRepository(kind, selectors).queryKindredResourcesWithName(kind, name, selectors, offset, limit);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public ResourceList queryKindredResources(String apiVersion, String kind, ResourceSelectors selectors, int offset, int limit) throws Exception {
        return selectListRepository(kind, selectors).queryKindredResources(apiVersion, kind, selectors, offset, limit);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public ResourceList queryKindredResourcesWithName(String apiVersion, String kind, String name, ResourceSelectors selectors, int offset, int limit) throws Exception {
        return selectListRepository(kind, selectors).queryKindredResourcesWithName(apiVersion, kind, name, selectors, offset, limit);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Resource moveResource(String apiVersion, String namespace, String kind, String name, String toNamespace, String toName) throws Exception {
        return selectRepository(kind).moveResource(apiVersion, namespace, kind, name, toNamespace, toName);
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
        return dbResourceRepository.storeUpdate(resource);
    }

    @Override
    public Resource storeResource(Resource resource) throws Exception {
        return dbResourceRepository.storeResource(resource);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Resource storeResource(Resource resource, boolean checks) throws Exception {
        return dbResourceRepository.storeResource(resource, checks);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Resource deleteResource(String apiVersion, String kind, String namespace, String name) throws Exception {
        return selectRepository(kind).deleteResource(apiVersion, kind, namespace, name);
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
        return dbResourceRepository.queryKindredResources(clazz);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public List<Resource> queryKindredResources(String kind, ResourceSelectors selectors) throws Exception {
        return selectRepository(kind).queryKindredResources(kind, selectors);
    }

    /**
     * {@inheritDoc}
     */
    public ResourceList queryResourceLog(String apiVersion, String kind, String namespace, String name, Long start, Long end, Long from, Long to,ResourceSelectors selectors, int offset, int limit) throws Exception {
        return dbResourceRepository.queryResourceLog(apiVersion, kind, namespace, name, start, end, from, to, selectors, offset, limit);
    }

    private ResourceRepository selectListRepository(String kind, ResourceSelectors selectors) throws Exception {
        var repository = selectRepository(kind);
        if (selectors != null && selectors.getExpansion() != null && repository != dbResourceRepository) {
            throw new BadRequestException("expand requires a database-backed kind.");
        }
        return repository;
    }

    /**
     * Selects the appropriate backing repository for the given resource kind.
     *
     * <p>Routes LDAP kinds ({@code user}, {@code group}) to the LDAP repository and all others to the
     * database repository. Routing is by kind name only: resolving the kind's apiVersion here would fail
     * for a kind defined in more than one API group (for example {@code Statement} in
     * {@code context.chthonios.org/v1} and {@code rdf.chthonios.org/v1}), even when the caller knows it.</p>
     *
     * @param kind the resource kind to route
     * @return the backing repository to use
     */
    private ResourceRepository selectRepository(String kind) throws Exception {
        return ("user".equalsIgnoreCase(kind) || "group".equalsIgnoreCase(kind))
                ? ldapResourceRepository
                :  dbResourceRepository;
    }
}
