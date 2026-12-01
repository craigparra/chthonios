package org.chthonios.iac.service.repository;

import org.chthonios.iac.service.ResourceRepository;
import org.chthonios.iac.service.controller.LDAPController;
import tools.jackson.databind.ObjectMapper;
import org.chthonios.iac.model.core.ResourceList;
import org.chthonios.iac.model.core.ResourceSelectors;
import org.chthonios.iac.bus.ResourceFieldSelectorRoutes;
import org.chthonios.iac.service.ResourceRegistry;
import org.chthonios.ldap.sdk.Ldap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import static org.chthonios.core.conf.Components.IAC_REPOSITORY_LDAP;
import static org.chthonios.core.conf.Properties.DATABASE_QUERY_LIMIT_DEFAULT;

/**
 * LDAP-backed {@link ResourceRepository} stub for
 * {@code user} and {@code group} resource kinds.
 *
 * <p>This implementation signals that LDAP-based resource queries (e.g. listing all users or
 * groups) are not supported through the generic repository interface. All query operations
 * throw {@link UnsupportedOperationException}. Actual LDAP interactions are handled by the
 * {@link LDAPController} directly.</p>
 *
 * @since 1.0.0
 */
@Component(IAC_REPOSITORY_LDAP)
public class LdapResourceRepository extends AbstractResourceRepository {

    @Autowired
    protected Ldap ldap;

    /**
     * Creates a new LDAP repository.
     *
     * @param objectMapper                Jackson mapper for resource (de)serialisation
     * @param resourceRegistry            registry for API version resolution
     * @param resourceFieldSelectorRoutes Camel route for field selector evaluation
     * @param queryLimit                  default query limit
     */
    protected LdapResourceRepository(ObjectMapper objectMapper, ResourceRegistry resourceRegistry, ResourceFieldSelectorRoutes resourceFieldSelectorRoutes, @Value(DATABASE_QUERY_LIMIT_DEFAULT) int queryLimit) {
        super(objectMapper, resourceRegistry, resourceFieldSelectorRoutes, queryLimit);
    }

    /**
     * Not supported by the LDAP repository.
     *
     * @param kind   the resource kind
     * @param offset the pagination offset
     * @param limit  the maximum number of results
     * @return never returns normally
     * @throws Exception always throws {@link UnsupportedOperationException}
     */
    @Override
    public ResourceList queryKindredResources(String kind, int offset, int limit) throws Exception {
        return queryKindredResources(kind, ResourceSelectors.emptySet(), offset, limit);
    }

    /**
     * Not supported by the LDAP repository.
     *
     * @param kind      the resource kind
     * @param selectors resource selectors
     * @param offset    the pagination offset
     * @param limit     the maximum number of results
     * @return never returns normally
     * @throws UnsupportedOperationException always
     */
    @Override
    public ResourceList queryKindredResources(String kind,  ResourceSelectors selectors, int offset, int limit) throws Exception {
        throw new UnsupportedOperationException("queryNamespaceResources is not supported by this implementation");
    }

    /**
     * Not supported by the LDAP repository.
     *
     * @param apiVersion the API version
     * @param kind       the resource kind
     * @param namespace  the namespace
     * @param selectors  resource selectors
     * @param offset     the pagination offset
     * @param limit      the maximum number of results
     * @return never returns normally
     * @throws UnsupportedOperationException always
     */
    @Override
    public ResourceList queryNamespaceResources(String apiVersion, String kind, String namespace, ResourceSelectors selectors, int offset, int limit) throws Exception {
        throw new UnsupportedOperationException("queryNamespaceResources is not supported by this implementation");
    }

    /**
     * Not supported by the LDAP repository.
     *
     * @param namespace the namespace
     * @param offset    the pagination offset
     * @param limit     the maximum number of results
     * @return never returns normally
     * @throws UnsupportedOperationException always
     */
    @Override
    public ResourceList queryNamespaceResources(String namespace, int offset, int limit) throws Exception {
        throw new UnsupportedOperationException("queryNamespaceResources is not supported by this implementation");
    }

}
