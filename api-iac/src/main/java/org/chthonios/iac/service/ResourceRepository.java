package org.chthonios.iac.service;


import org.chthonios.iac.model.core.*;
import org.chthonios.iac.service.repository.DatabaseResourceRepository;
import org.chthonios.iac.service.scope.TypeRevision;

import java.util.Collection;
import java.util.List;

/**
 * Repository abstraction for IAC resource persistence and retrieval operations.
 *
 * <p>{@link DatabaseResourceRepository} stores all built-in and custom resources.
 * An omitted API version must resolve to a single version for the requested kind.</p>
 *
 * @since 1.0.0
 */
public interface ResourceRepository {

    /**
     * Queries all resources of the given kind without selector filtering.
     *
     * @param kind   the resource kind
     * @param offset pagination offset
     * @param limit  maximum number of results
     * @return a paginated {@link ResourceList}
     * @throws Exception if the query fails
     */
    ResourceList queryKindredResources(String kind, int offset, int limit) throws Exception;

    /**
     * Queries all resources of the given kind with optional selector filtering.
     *
     * @param kind      the resource kind
     * @param selectors label and field selectors
     * @param offset    pagination offset
     * @param limit     maximum number of results
     * @return a paginated {@link ResourceList}
     * @throws Exception if the query fails
     */
    ResourceList queryKindredResources(String kind, ResourceSelectors selectors, int offset, int limit) throws Exception;

    /**
     * Queries resources of the given kind in the specified namespace.
     *
     * @param apiVersion the API version
     * @param kind       the resource kind
     * @param namespace  the target namespace
     * @param selectors  label and field selectors
     * @param offset     pagination offset
     * @param limit      maximum number of results
     * @return a paginated {@link ResourceList}
     * @throws Exception if the query fails
     */
    ResourceList queryNamespaceResources(String apiVersion, String kind, String namespace, ResourceSelectors selectors, int offset, int limit) throws Exception;

    /**
     * Queries all resources in the given namespace across all kinds.
     *
     * @param namespace the target namespace
     * @param offset    pagination offset
     * @param limit     maximum number of results
     * @return a paginated {@link ResourceList}
     * @throws Exception if the query fails
     */
    ResourceList queryNamespaceResources(String namespace, int offset, int limit) throws Exception;

    /** Names a kind in one API version. */
    record KindReference(String apiVersion, String kind) {}

    /** Lists the kinds that a namespace holds. */
    default List<KindReference> queryNamespaceKinds(String namespace) throws Exception {
        throw new UnsupportedOperationException("queryNamespaceKinds is not supported by this implementation");
    }

    /** Lists one page of a namespace's resources, as if it held none of the hidden kinds. */
    default ResourceList queryNamespaceResources(String namespace, Collection<KindReference> hidden, ResourceSelectors selectors, int offset, int limit) throws Exception {
        throw new UnsupportedOperationException("queryNamespaceResources is not supported by this implementation");
    }

    default ResourceList queryNamespaceSubResources(String namespace, ResourceSelectors selectors, int offset, int limit) throws Exception{
        throw new UnsupportedOperationException("queryNamespaceSubResources is not supported by this implementation");
    }

    default List<Resource> queryNamespaceResources(String apiVersion, String kind, String namespace, ResourceSelectors selectors) throws Exception {
        throw new UnsupportedOperationException("queryNamespaceResources by selectors is not supported by this implementation");
    }

    default Resource queryResource(String apiVersion, String kind, String namespace, String name) throws Exception{
        throw new UnsupportedOperationException("queryResource by name is not supported by this implementation");
    }

    /**
     * Reads the names of all resources of a kind in some namespaces, in one query and without loading the resources.
     * No name is missed because another resource is deleted at the same time, as with pages.
     *
     * @param apiVersion the API version of the kind
     * @param kind       the resource kind
     * @param namespaces the namespaces as they are stored: the empty one and {@code default} are different
     * @return metadata that holds only the namespace and name of each resource
     * @throws Exception if the query fails
     */
    default List<ResourceMetadata> queryResourceNames(String apiVersion, String kind, List<String> namespaces) throws Exception {
        throw new UnsupportedOperationException("queryResourceNames is not supported by this implementation");
    }

    default ResourceList queryKindredResourcesWithName(String kind, String name, ResourceSelectors selectors, int offset, int limit) throws Exception {
        throw new UnsupportedOperationException("queryKindredResourcesWithName is not supported by this implementation");
    }

    /**
     * Queries one API version of a kind across namespaces.
     *
     * @param apiVersion the API version to match, or empty to leave resolution to the repository
     * @param kind       the resource kind
     * @param selectors  label and field selectors
     * @param offset     pagination offset
     * @param limit      maximum number of results
     * @return a paginated {@link ResourceList}
     * @throws Exception if the query fails
     */
    default ResourceList queryKindredResources(String apiVersion, String kind, ResourceSelectors selectors, int offset, int limit) throws Exception {
        return queryKindredResources(kind, selectors, offset, limit);
    }

    /**
     * Queries one API version of a named resource across namespaces.
     *
     * @param apiVersion the API version to match, or empty to leave resolution to the repository
     * @param kind       the resource kind
     * @param name       the resource name
     * @param selectors  label and field selectors
     * @param offset     pagination offset
     * @param limit      maximum number of results
     * @return a paginated {@link ResourceList}
     * @throws Exception if the query fails
     */
    default ResourceList queryKindredResourcesWithName(String apiVersion, String kind, String name, ResourceSelectors selectors, int offset, int limit) throws Exception {
        return queryKindredResourcesWithName(kind, name, selectors, offset, limit);
    }

    default Resource moveResource(String apiVersion, String namespace, String kind, String name, String toNamespace, String toName) throws Exception{
        throw new UnsupportedOperationException("moveResource is not supported by this implementation");
    }

    default ResourceList toResourceList(List<Resource> resources, int limit, int offset, int count) {
        var md = new ResultListMetadata(limit, offset, count);
        var spec = new ResourceListSpec(resources);
        return new ResourceList(md, spec);
    }

    /** The checked store may return the current row unchanged for an idempotent request. */
    record StoreResult(Resource resource, boolean changed) {}

    /** Stores an update and reports whether it changed the resource. This default always reports a change. */
    default StoreResult storeUpdate(Resource resource) throws Exception {
        return new StoreResult(storeResource(resource), true);
    }

    default Resource storeResource(Resource resource) throws Exception {
        throw new UnsupportedOperationException("storeResource is not supported by this implementation");
    }

    default Resource storeResource(Resource resource, boolean checks) throws Exception {
        throw new UnsupportedOperationException("storeResource is not supported by this implementation");
    }

    default Resource deleteResource(String apiVersion, String kind, String namespace, String name) throws Exception {
        throw new UnsupportedOperationException("deleteResource is not supported by this implementation");
    }

    default ApiGroup findApiGroup(String name) throws Exception {
        throw new UnsupportedOperationException("findApiGroup is not supported by this implementation");
    }

    default Aliases findAliases(String name) throws Exception {
        throw new UnsupportedOperationException("findAliases is not supported by this implementation");
    }

    default <T extends Resource> List<T> queryKindredResources(Class<T> clazz) throws Exception {
        throw new UnsupportedOperationException("queryKindredResources by class is not supported by this implementation");
    }

    /**
     * Returns the revision of a list that the current transaction sees, or {@code null} if this repository doesn't keep
     * one, so that each operation must load the list for itself.
     */
    default Long typeRevision(TypeRevision list) {
        return null;
    }

    /** Reads a qualified authority kind in key order. Fail closed on overflow without counting all rows. */
    default <T extends Resource> List<T> queryAuthorityResources(Class<T> type, int limit) throws Exception {
        throw new UnsupportedOperationException("Bounded authority reads are not supported by this implementation");
    }

    /** Reads every page of one qualified kind. */
    default List<Resource> queryKindredResources(String apiVersion, String kind, ResourceSelectors selectors) throws Exception {
        throw new UnsupportedOperationException("Qualified kind queries are not supported by this implementation");
    }

    default List<Resource> queryKindredResources(String kind, ResourceSelectors selectors) throws Exception {
        throw new UnsupportedOperationException("queryKindredResources by selectors is not supported by this implementation");
    }

    default ResourceList queryResourceLog(String apiVersion, String kind, String namespace, String name, Long start, Long end, Long from, Long to, ResourceSelectors selectors, int offset, int limit) throws Exception {
        throw new UnsupportedOperationException("queryResourceLog by selectors is not supported by this implementation");
    }


}
