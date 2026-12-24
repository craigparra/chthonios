package org.chthonios.iac.service.repository;

import org.chthonios.core.lang.ConflictException;
import org.chthonios.iac.service.ResourceRepository;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.core.lang.ResourceNotFoundException;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.iac.lang.ResourceIndexingException;
import org.chthonios.iac.model.core.*;
import org.chthonios.iac.bus.ResourceFieldSelectorRoutes;
import org.chthonios.iac.bus.ResourceOutputTransformerRoutes;
import org.chthonios.iac.service.ResourceRegistry;
import org.chthonios.iac.service.scope.IndexTrust;
import org.chthonios.iac.service.scope.RepositoryParticipation;
import org.chthonios.iac.service.scope.TypeRevision;
import org.springframework.beans.factory.ObjectProvider;
import java.util.concurrent.Callable;
import com.zaxxer.hikari.HikariDataSource;
import org.apache.commons.lang3.ArrayUtils;
import org.apache.commons.lang3.ObjectUtils;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAC;
import static org.chthonios.core.conf.Properties.DATABASE_QUERY_LIMIT_DEFAULT;

/**
 * Postgres-backed (SQL) {@link ResourceRepository} implementation.
 *
 * <p>Provides all resource lifecycle operations against the {@code resources} and
 * {@code resource_log} SQL tables via Spring's {@link JdbcTemplate}. Key responsibilities include:
 * <ul>
 *   <li>Full CRUD with optimistic-locking {@code FOR UPDATE} on get operations within transactions</li>
 *   <li>In-memory full-text search indexing via configurable index policy columns</li>
 *   <li>Label and field selector evaluation in-database (SQL) and in-process (Camel expressions)</li>
 *   <li>Revision stamping, SHA-256 ETag computation, and annotation-driven log policy filtering</li>
 *   <li>Pagination, namespace hierarchy traversal, and sub-resource child queries</li>
 * </ul>
 * </p>
 *
 * @since 1.0.0
 */
@Component("resourceRepository")
public class DatabaseResourceRepository extends AbstractResourceRepository {

    /** The columns a resource is read from (see {@link #mapRowToResource}). All the others are worked out from them. */
    private static final List<String> SOURCE_COLUMNS = List.of(
            "api_version", "kind_val", "namespace_val", "name_val", "labels", "annotations", "spec");

    /** How often to try to re-index a resource that keeps changing. */
    private static final int REINDEX_ATTEMPTS = 10;

    private final Logger logger = LoggerFactory.getLogger(DatabaseResourceRepository.class);

    @Autowired
    @Qualifier(JDBC_TEMPLATE_IAC)
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ResourceExpansionQuery expansionQuery;

    @Value(DATABASE_QUERY_LIMIT_DEFAULT)
    private int queryLimit;

    private final ResourceOutputTransformerRoutes resourceOutputTransformerRoutes;

    @Autowired
    private IndexTrust indexTrust = new IndexTrust();

    @Autowired
    private ObjectProvider<RepositoryParticipation> participation;

    /** Returns the participant that captures changes for resource scopes. */
    public RepositoryParticipation writer() {
        return participation.getObject();
    }

    /** Copies a resource, so that a retried transaction starts from the original input. */
    public Resource attemptInput(Resource resource) {
        return RepositoryParticipation.detach(objectMapper, resource);
    }

    private <T> T write(String verb, Resource resource, Callable<T> action) throws Exception {
        var metadata = resource.getMetadata();
        return writer().internal(verb, resolveVersion(resource.getApiVersion(), resource.getKind()),
                resource.getKind(), metadata.getNamespace(), metadata.getName(), action);
    }

    /** Guards resources_log timestamp generation so no two rows in this JVM share a millisecond. */
    private final AtomicLong lastLogTimestamp = new AtomicLong(0);

    protected DatabaseResourceRepository(ObjectMapper objectMapper, ResourceRegistry resourceRegistry, ResourceFieldSelectorRoutes resourceFieldSelectorRoutes, ResourceOutputTransformerRoutes resourceOutputTransformerRoutes, @Value(DATABASE_QUERY_LIMIT_DEFAULT) int queryLimit) {
        super(objectMapper, resourceRegistry, resourceFieldSelectorRoutes, queryLimit);
        this.resourceOutputTransformerRoutes = resourceOutputTransformerRoutes;
    }

    private String resolveVersion(String apiVersion, String kind) throws Exception {
        return StringUtils.isEmpty(apiVersion) ? resourceRegistry.getApiVersion(kind) : apiVersion;
    }

    public List<Resource> storeResources(List<Resource> resources) throws Exception {
        return writer().internal("store", null, null, null, null, () -> {
            var stored = new ArrayList<Resource>(resources.size());
            for (Resource resource : resources) stored.add(storeResource(resource));
            return stored;
        });
    }

    @Override
    public Aliases findAliases(String name) throws Exception {
        return (Aliases) queryGlobalResource("iac.chthonios.org/v1", "Aliases", name);
    }

    @Override
    public ApiGroup findApiGroup(String name) throws Exception {
        return (ApiGroup) queryGlobalResource("iac.chthonios.org/v1", "ApiGroup", name);
    }

    public Resource queryGlobalResource(String apiVersion, String kind, String name) throws Exception {
        return queryResource(apiVersion, kind, "", name);
    }

    @Override
    public Resource queryResource(String apiVersion, String kind, String namespace, String name) throws Exception {
        apiVersion = resolveVersion(apiVersion, kind);
        List<Map<String, Object>> rows = null;
        if (name != null && !name.isEmpty()) {
            var start = System.currentTimeMillis();
            // h2 doesn't support FOR SHARE syntax
            var ds = jdbcTemplate.getDataSource();
            if (TransactionSynchronizationManager.isActualTransactionActive() || ds instanceof HikariDataSource pool && "org.h2.Driver".equals(pool.getDriverClassName())) {
                rows = jdbcTemplate.queryForList("""
                                select id, api_version, kind, kind_val, namespace, namespace_val, name, name_val, labels, annotations, spec
                                from resources 
                                where api_version = ? 
                                and kind = ? 
                                and namespace = ? 
                                and name = ?
                                for update of resources
                                """,
                        apiVersion,
                        kind.toLowerCase(Locale.ROOT),
                        Namespace.sqlise(namespace).toLowerCase(Locale.ROOT),
                        name.toLowerCase(Locale.ROOT));
            } else {
                rows = jdbcTemplate.queryForList("""                    
                                select id, api_version, kind, kind_val, namespace, namespace_val, name, name_val, labels, annotations, spec
                                from resources 
                                where api_version = ? 
                                and kind = ? 
                                and namespace = ? 
                                and name = ?
                                """,
                        apiVersion,
                        kind.toLowerCase(Locale.ROOT),
                        Namespace.sqlise(namespace).toLowerCase(Locale.ROOT),
                        name.toLowerCase(Locale.ROOT));
            }
            logger.trace("{} resources found in {}ms", rows.size(), System.currentTimeMillis() - start);
        }

        if (rows != null && !rows.isEmpty()) {
            return mapRowToResource(rows.getFirst());
        }
        throw new ResourceNotFoundException(String.format("No resource found for %s/%s with name %s", apiVersion, kind, name));
    }

    @Override
    public List<ResourceMetadata> queryResourceNames(String apiVersion, String kind, List<String> namespaces) throws Exception {
        apiVersion = resolveVersion(apiVersion, kind);
        var params = new ArrayList<Object>(List.of(apiVersion, kind.toLowerCase(Locale.ROOT)));
        namespaces.forEach(n -> params.add(n.toLowerCase(Locale.ROOT)));
        return jdbcTemplate.query(String.format("""
                        select namespace_val, name_val
                        from resources
                        where api_version = ?
                        and kind = ?
                        and namespace in (%s)
                        """, String.join(",", namespaces.stream().map(n -> "?").toList())),
                (row, i) -> new ResourceMetadata(row.getString("name_val"), row.getString("namespace_val")),
                params.toArray());
    }

    public Resource mapRowToResource(Map<String, Object> row) throws Exception {
        Resource resource = new Resource();
        resource.setApiVersion(row.get("api_version") != null ? row.get("api_version").toString() : "iac.chthonios.org/v1");
        resource.setKind(row.get("kind_val").toString());
        ResourceMetadata resourceMetadata = new ResourceMetadata();
        resourceMetadata.setNamespace(row.get("namespace_val").toString());
        resourceMetadata.setName(row.get("name_val").toString());
        resource.setMetadata(resourceMetadata);
        if (row.get("spec") != null) {
            resource.setSpec(objectMapper.readValue(new String((byte[]) row.get("spec")), Object.class));
        }
        if (row.get("labels") != null) {
            resource.getMetadata().setLabels(objectMapper.readValue(new String((byte[]) row.get("labels")), new TypeReference<>() {
            }));
        }
        if (row.get("annotations") != null) {
            resource.getMetadata().setAnnotations(objectMapper.readValue(new String((byte[]) row.get("annotations")), new TypeReference<>() {
            }));
        }
        var resp = resourceRegistry.convertResourceType(resource);
        resp.setId(row.get("id").toString());
        return resp;
    }

    @Override
    public List<Resource> queryNamespaceResources(String apiVersion, String kind, String namespace, ResourceSelectors selectors) throws Exception {
        apiVersion = resolveVersion(apiVersion, kind);
        ResourceList resources = queryNamespaceResources(apiVersion, kind, namespace, selectors, 0, queryLimit);
        var page = 1;
        while (resources.getMetadata().isContinue()) {
            var next = queryNamespaceResources(apiVersion, kind, namespace, selectors, queryLimit * page, queryLimit);
            page++;
            resources.add(next);
        }
        return resources.getSpec().getItems();
    }

    @Override
    public ResourceList queryNamespaceResources(String apiVersion, String kind, String namespace, ResourceSelectors selectors, int offset, int limit) throws Exception {
        apiVersion = resolveVersion(apiVersion, kind);
        if (selectors != null && selectors.getExpansion() != null) {
            return expansionQuery.execute(this, apiVersion, kind, namespace, null, selectors, offset, ceiling(limit));
        }
        List<Map<String, Object>> rows;
        var cid = ThreadLocalState.headers.get().get(CORRELATION_ID);
        var start = System.currentTimeMillis();
        // Index columns come from the policy for this apiVersion and kind (qualified name first, then bare kind).
        var indexPolicy = resourceRegistry.getResourceLocalCache()
                .getResourceIndexPolicyName(apiVersion, kind);
        rows = jdbcTemplate.queryForList("""
                        select count(*) as count 
                        from resources r 
                        where api_version = ? 
                        and kind = ? 
                        and namespace = ?
                        """ + getWhereClauseConditions(selectors, indexPolicy),
                ArrayUtils.addAll(new Object[]{
                                apiVersion,
                                kind.toLowerCase(Locale.ROOT),
                                namespace.toLowerCase(Locale.ROOT)
                        }, getWhereClauseVariables(selectors, indexPolicy)
                )

        );

        var count = Integer.parseInt(rows.getFirst().get("count").toString());

        rows = jdbcTemplate.queryForList("""
                        select r.id,  api_version, kind, kind_val, namespace, namespace_val, name, name_val, labels, annotations, spec
                        from resources  r 
                        where api_version = ? 
                        and kind = ? 
                        and namespace = ?
                        """
                        + getWhereClauseConditions(selectors, indexPolicy)
                        + getOrderByClause(selectors, indexPolicy)
                        + " LIMIT ? OFFSET ?",
                ArrayUtils.addAll(new Object[]{
                                apiVersion,
                                kind.toLowerCase(Locale.ROOT),
                                namespace.toLowerCase(Locale.ROOT)
                        },
                        ArrayUtils.addAll(getWhereClauseVariables(selectors, indexPolicy),
                                new Object[]{ceiling(limit), offset})
                )
        );

        logger.trace("{} resources found in {}ms for x-chth-correlation-id {}", rows.size(), System.currentTimeMillis() - start, cid);
        return matchSelectors(mapResources(rows), selectors, rows.size(), offset, count);
    }


    @Override
    public ResourceList queryNamespaceResources(String namespace, int offset, int limit) throws Exception {
        return queryNamespaceResources(Namespace.sqlise(namespace), null, offset, limit);
    }

    @Override
    public ResourceList queryNamespaceSubResources(String namespace, ResourceSelectors selectors, int offset, int limit) throws Exception {
        return queryNamespaceResources(Namespace.sqlise(namespace), selectors, offset, limit);
    }

    public ResourceList queryNamespaceResources(String namespace, ResourceSelectors selectors, int offset, int limit) throws Exception {
        return queryNamespaceResources(namespace, List.of(), selectors, offset, limit);
    }

    @Override
    public List<KindReference> queryNamespaceKinds(String namespace) {
        return jdbcTemplate.query("select distinct api_version, kind from resources where namespace = ?",
                (row, i) -> new KindReference(row.getString("api_version"), row.getString("kind")),
                Namespace.sqlise(namespace).toLowerCase(Locale.ROOT));
    }

    @Override
    public ResourceList queryNamespaceResources(String namespace, Collection<KindReference> hidden, ResourceSelectors selectors, int offset, int limit) throws Exception {
        var visible = " and not (api_version = ? and kind = ?)".repeat(hidden.size());
        List<Map<String, Object>> rows = new ArrayList<>();
        var count = 0;
        if (namespace != null && !namespace.isEmpty()) {
            var cid = ThreadLocalState.headers.get().get(CORRELATION_ID);
            var start = System.currentTimeMillis();
            rows = jdbcTemplate.queryForList("select count(*) as count from resources r  where namespace = ?" + visible
                            + getWhereClauseConditions(selectors),
                    ArrayUtils.addAll(namespaceVariables(namespace, hidden), getWhereClauseVariables(selectors)));

            count = Integer.parseInt(rows.getFirst().get("count").toString());

            rows = jdbcTemplate.queryForList("""
                            select r.id,  api_version, kind, kind_val, namespace, namespace_val, name, name_val, labels, annotations, spec
                            from resources r 
                            where namespace = ?
                            """ + visible + getWhereClauseConditions(selectors)
                            + getOrderByClause(selectors) + " LIMIT ? OFFSET ?",
                    ArrayUtils.addAll(namespaceVariables(namespace, hidden),
                            ArrayUtils.addAll(getWhereClauseVariables(selectors),
                                    new Object[]{ceiling(limit), offset})
                    )
            );
            logger.trace("{} resources found in {}ms for x-chth-correlation-id {}", rows.size(), System.currentTimeMillis() - start, cid);
        }

        return matchSelectors(mapResources(rows), selectors, rows.size(), offset, count);
    }

    private static Object[] namespaceVariables(String namespace, Collection<KindReference> hidden) {
        var variables = new ArrayList<Object>(List.of(namespace.toLowerCase(Locale.ROOT)));
        for (var kind : hidden) {
            variables.add(kind.apiVersion());
            variables.add(kind.kind());
        }
        return variables.toArray();
    }

    @Override
    public <T extends Resource> List<T> queryAuthorityResources(Class<T> type, int limit) throws Exception {
        if (limit < 1) throw new IllegalArgumentException("Expected positive authority budget");
        // Use the unique (api_version, kind, namespace, name) index. This read needs
        // neither the unrestricted total count nor selector and expansion processing.
        var rows = jdbcTemplate.queryForList("""
                select id, api_version, kind_val, namespace_val, name_val, labels, annotations, spec
                from resources where api_version = ? and kind = ?
                order by namespace, name limit ?
                """, resourceRegistry.apiVersionForType(type), type.getSimpleName().toLowerCase(Locale.ROOT), limit + 1L);
        if (rows.size() > limit) throw new IllegalStateException("Authority snapshot exceeds configured budget");
        return mapResources(rows).stream().map(type::cast).toList();
    }

    @Override
    public Long typeRevision(TypeRevision list) {
        return list.read(jdbcTemplate);
    }

    @Override
    public <T extends Resource> List<T> queryKindredResources(Class<T> clazz) throws Exception {
        // Typed cache loads have a fixed API version, even when a CRD shares the kind.
        var version = resourceRegistry.apiVersionForType(clazz);
        return queryKindredResources(version, clazz.getSimpleName(), ResourceSelectors.emptySet())
                .stream().map(clazz::cast).toList();
    }

    @Override
    public ResourceList queryKindredResources(String kind, int offset, int limit) throws Exception {
        return queryKindredResources(kind, ResourceSelectors.emptySet(), offset, limit);
    }

    @Override
    public List<Resource> queryKindredResources(String kind, ResourceSelectors selectors) throws Exception {
        return queryKindredResources(null, kind, selectors);
    }

    @Override
    public List<Resource> queryKindredResources(String apiVersion, String kind, ResourceSelectors selectors) throws Exception {
        apiVersion = resolveVersion(apiVersion, kind);
        ResourceList resources = queryKindredResources(apiVersion, kind, selectors, 0, queryLimit);
        var page = 1;
        while (resources.getMetadata().isContinue()) {
            var next = queryKindredResources(apiVersion, kind, selectors, queryLimit * page, queryLimit);
            page++;
            resources.add(next);
        }
        return resources.getSpec().getItems();
    }

    public ResourceList queryKindredResources(String kind, ResourceSelectors selectors, int offset, int limit) throws Exception {
        return queryKindredResources(null, kind, selectors, offset, limit);
    }

    @Override
    public ResourceList queryKindredResources(String apiVersion, String kind, ResourceSelectors selectors, int offset, int limit) throws Exception {
        return queryKindred(apiVersion, kind, null, selectors, offset, limit);
    }

    @Override
    public ResourceList queryKindredResourcesWithName(String kind, String name, ResourceSelectors selectors, int offset, int limit) throws Exception {
        return queryKindredResourcesWithName(null, kind, name, selectors, offset, limit);
    }

    @Override
    public ResourceList queryKindredResourcesWithName(String apiVersion, String kind, String name, ResourceSelectors selectors, int offset, int limit) throws Exception {
        return queryKindred(apiVersion, kind, name, selectors, offset, limit);
    }

    /**
     * Queries one API version of a kind across namespaces, optionally limited to a name.
     */
    private ResourceList queryKindred(String apiVersion, String kind, String name, ResourceSelectors selectors, int offset, int limit) throws Exception {
        apiVersion = resolveVersion(apiVersion, kind);
        if (selectors != null && selectors.getExpansion() != null) {
            return expansionQuery.execute(this, apiVersion, kind, null, name, selectors, offset, ceiling(limit));
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        var count = 0;
        if (kind != null && !kind.isEmpty()) {
            var cid = ThreadLocalState.headers.get().get(CORRELATION_ID);
            var start = System.currentTimeMillis();
            // Loading the index policies themselves must not recursively request the policy cache.
            boolean indexed = selectors != null && (ObjectUtils.isNotEmpty(selectors.getFilters()) || ObjectUtils.isNotEmpty(selectors.getSorts()));
            var indexPolicy = indexed ? resourceRegistry.getResourceLocalCache().getResourceIndexPolicyName(apiVersion, kind) : kind;
            var conditions = "where api_version = ? and kind = ?" + (name != null ? " and name = ?" : "") + "\n";
            List<Object> params = new ArrayList<>(List.of(apiVersion, kind.toLowerCase(Locale.ROOT)));
            if (name != null) params.add(name.toLowerCase(Locale.ROOT));

            rows = jdbcTemplate.queryForList("select count(*) as count from resources r " + conditions
                            + getWhereClauseConditions(selectors, indexPolicy),
                    ArrayUtils.addAll(params.toArray(), getWhereClauseVariables(selectors, indexPolicy)));

            count = Integer.parseInt(rows.getFirst().get("count").toString());

            rows = jdbcTemplate.queryForList("""
                            select r.id,  api_version, kind, kind_val, namespace, namespace_val, name, name_val, labels, annotations, spec
                            from resources r
                            """
                            + conditions
                            + getWhereClauseConditions(selectors, indexPolicy)
                            + getOrderByClause(selectors, indexPolicy)
                            + " LIMIT ? OFFSET ?",
                    ArrayUtils.addAll(params.toArray(),
                            ArrayUtils.addAll(getWhereClauseVariables(selectors, indexPolicy),
                                    new Object[]{ceiling(limit), offset})
                    ));
            logger.trace("{} resources found in {}ms for x-chth-correlation-id {}", rows.size(), System.currentTimeMillis() - start, cid);
        }
        return matchSelectors(mapResources(rows), selectors, rows.size(), offset, count);
    }

    /** Converts database rows to resources. */
    List<Resource> mapResources(List<Map<String, Object>> rows) throws Exception {
        var cid = ThreadLocalState.headers.get().get(CORRELATION_ID);
        List<Resource> resources = new ArrayList<>();
        if (rows != null && !rows.isEmpty()) {
            var start = System.currentTimeMillis();
            for (Map<String, Object> row : rows) {
                resources.add(mapRowToResource(row));
            }
            logger.trace("{} resources mapped in {}ms  for x-chth-correlation-id {}", rows.size(), System.currentTimeMillis() - start, cid);
        }
        return resources;
    }

    @Override
    public Resource moveResource(String apiVersion, String namespace, String kind, String name, String toNamespace, String toName) throws Exception {
        var version = resolveVersion(apiVersion, kind);
        RepositoryParticipation.checkMove(version, kind);
        return writer().internal("move", version, kind, namespace, name, () ->
                doMoveResource(version, Namespace.sqlise(namespace), kind, name, Namespace.sqlise(toNamespace), toName));
    }

    private Resource doMoveResource(String apiVersion, String namespace, String kind, String name, String toNamespace, String toName) throws Exception {
        writer().authorizeMove(apiVersion, kind, namespace, name, toNamespace, toName);
        var resource = queryResource(apiVersion, kind, namespace, name);
        resource.getMetadata().setNamespace(toNamespace);
        resource.getMetadata().setName(toName);
        writer().mutate("move", resource.id, () -> updateRow(resource, resource.id));
        return resource;
    }

    @Override
    public Resource storeResource(Resource resource) throws Exception {
        return storeResource(resource, true);
    }

    @Override
    public Resource storeResource(Resource resource, boolean checks) throws Exception {
        return write("store", resource, () -> store(attemptInput(resource), checks)).resource();
    }

    @Override
    public StoreResult storeUpdate(Resource resource) throws Exception {
        return write("update", resource, () -> store(attemptInput(resource), true));
    }

    // Protected previews exercise the same mutation path, including generated
    // changes and cascades. The outer coordinator rolls the transaction back.
    private boolean skipPreviewWrite() {
        return Boolean.parseBoolean(ThreadLocalState.headers.get().get(IAC_DRY_RUN)) && !writer().stagePreview();
    }

    private StoreResult store(Resource resource, boolean checks) throws Exception {
        if (StringUtils.isEmpty(resource.getApiVersion())) {
            resource.setApiVersion(resourceRegistry.getApiVersion(resource.getKind()));
        }
        resource.getMetadata().setNamespace(Namespace.sqlise(resource.getMetadata().getNamespace()));
        logger.trace("Storing resource {}",resource);
        boolean dryRun = skipPreviewWrite();

        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                        select id, api_version, kind, kind_val, namespace, namespace_val, name, name_val, labels, annotations, spec 
                        from resources 
                        where api_version = ? 
                        and kind = ? 
                        and namespace = ? 
                        and name = ?
                        """,
                resource.getApiVersion(),
                resource.getKind().toLowerCase(Locale.ROOT),
                resource.getMetadata().getNamespace() != null ? resource.getMetadata().getNamespace().toLowerCase(Locale.ROOT) : "",
                resource.getMetadata().getName().toLowerCase(Locale.ROOT));

        if (!dryRun) {
            if (rows.isEmpty()) {
                resource.setId(UUID.randomUUID().toString());
                writer().mutate("create", resource.id, () -> insertRow(resource));
            } else {
                var stored = mapRowToResource(rows.getFirst());

                if (checks && isIdempotent(resource, stored)) {
                    return new StoreResult(stored, false);
                }
                if (checks) optimisticLock(resource, stored);


                resource.setId(rows.getFirst().get("id").toString());
                resource.getMetadata().setAnnotations(mergeAnnotations(resource.getMetadata().getAnnotations(), stored.getMetadata().getAnnotations()));
                writer().mutate("update", resource.id, () -> updateRow(resource, resource.id));
            }
        }
        logger.trace("Stored resource {}",resource);
        return new StoreResult(resource, !dryRun);
    }

    private Map<String, Object> mergeAnnotations(Map<String, Object> update, Map<String, Object> stored) {
        var merged = new HashMap<String, Object>();
        if (ObjectUtils.isEmpty(update)) {
            return stored;
        }
        if (ObjectUtils.isNotEmpty(update)) {
            // add all stored annotation that are not set to null or blank in the update (to be deleted)
            if (stored != null) {
                for (String key : stored.keySet()) {
                    if (!(update.containsKey(key) && ObjectUtils.isEmpty(update.get(key)))) {
                        merged.put(key, stored.get(key));
                    }
                }
            }
            // overwrite all updated annotations (non-null)
            for (String key : update.keySet()) {
                if (!ObjectUtils.isEmpty(update.get(key))) {
                    merged.put(key, update.get(key));
                }
            }
        }
        return merged;
    }

    @Override
    public Resource deleteResource(String apiVersion, String kind, String namespace, String name) throws Exception {
        var version = resolveVersion(apiVersion, kind);
        return writer().internal("delete", version, kind, namespace, name, () ->
                doDeleteResource(version, kind, Namespace.sqlise(namespace), name));
    }

    private Resource doDeleteResource(String apiVersion, String kind, String namespace, String name) throws Exception {
        apiVersion = resolveVersion(apiVersion, kind);
        var res = this.queryResource(apiVersion, kind, namespace, name);

        var parentRelation = getRelation(apiVersion, namespace, kind, name);
        var selectors = ResourceSelectors.emptySet().withFilter(String.format("parent = %s", parentRelation));

        ResourceList subResourcesList = queryNamespaceSubResources( namespace,  selectors, 0,  queryLimit);

        var page = 1;

        while (subResourcesList.getMetadata().isContinue()) {
            var next = queryNamespaceSubResources(namespace, selectors, queryLimit * page, queryLimit);
            page++;
            subResourcesList.add(next);
        }

        if (!skipPreviewWrite()) {
            if(subResourcesList != null && subResourcesList.getSpec().getItems()!=null){
                for(Resource subRes : subResourcesList.getSpec().getItems()){
                    resourceRegistry.getResourceService().delete(subRes);
                }
            }
            writer().mutate("delete", res.id, () -> jdbcTemplate.update("delete from resources where id=?", res.id));
        }
        return res;
    }
    protected String getRelation(String apiVersion, String namespace, String kind, String name) throws Exception {
        var ckind = resourceRegistry.getCanonicalKind(kind);
        if (StringUtils.isNotEmpty(kind) && StringUtils.isNotEmpty(name)){
            return String.format("%s/%s/%s/%s", StringUtils.isNotEmpty(apiVersion) ? apiVersion : resourceRegistry.getApiVersion(ckind), Namespace.normalise(namespace), ckind, name);
        }
        return null;
    }

    public Resource logResource(ResourceEventContext ctx) throws Exception {
        var resource = ctx.getResource();
        var ts = nextLogTimestamp();
        var uuid = resource.getId();
        var revision = resource.getMetadata().getAnnotations().get(Resource.Annotations.REVISION);
        var subject = ctx.getSubject();
        subject = subject == null ? "unknown" : subject;

        try {
            jdbcTemplate.update("""
                            insert into resources_log (timestamp,revision,subject,verb,id, api_version, kind, kind_val, namespace, namespace_val, name, name_val, labels, annotations, spec, context, result)
                            values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                            """,
                    ts,
                    revision,
                    subject,
                    ctx.verb,
                    uuid,
                    resource.getApiVersion(),
                    resource.getKind().toLowerCase(Locale.ROOT),
                    resource.getKind(),
                    resource.getMetadata().getNamespace().toLowerCase(Locale.ROOT),
                    resource.getMetadata().getNamespace(),
                    resource.getMetadata().getName().toLowerCase(Locale.ROOT),
                    resource.getMetadata().getName(),
                    objectMapper.writeValueAsString(resource.getMetadata().getLabels()).getBytes(),
                    objectMapper.writeValueAsString(resource.getMetadata().getAnnotations()).getBytes(),
                    objectMapper.writeValueAsString(resource.getSpec()).getBytes(),
                    objectMapper.writeValueAsString(ctx.executeContext).getBytes(),
                    objectMapper.writeValueAsString(ctx.executeResult).getBytes())
            ;
        } catch (DuplicateKeyException e) {
            // Residual cross-replica race: another JVM already logged this resource at this
            // millisecond. A dropped duplicate audit row is benign, so suppress rather than fail.
            logger.warn("Duplicate resources_log row for id={} ts={} revision={}, namespace={}, kind={}, name={}, verb={}", uuid, ts, revision, resource.getMetadata().getNamespace(), resource.getKind(), resource.getMetadata().getName(), ctx.verb );
        }

        return resource;
    }

    /**
     * Returns a monotonically increasing millisecond timestamp for this JVM, guaranteeing that no
     * two resources_log rows written by this process share a timestamp. This eliminates the
     * PRIMARY KEY (id, timestamp, revision) and UNIQUE (api_version, kind, namespace, name, timestamp)
     * collisions that occur when events for the same resource fire within the same millisecond
     * (e.g. re-entrant finalize cascades). Under a burst the value may run a few milliseconds ahead
     * of wall-clock, but it stays strictly increasing.
     */
    private long nextLogTimestamp() {
        while (true) {
            long last = lastLogTimestamp.get();
            long now = System.currentTimeMillis();
            long candidate = now > last ? now : last + 1;
            if (lastLogTimestamp.compareAndSet(last, candidate)) {
                return candidate;
            }
        }
    }

    public ResourceList queryResourceLog(String apiVersion, String kind, String namespace, String name, Long start, Long end, Long from, Long to, ResourceSelectors selectors, int offset, int limit) throws Exception {
        apiVersion = resolveVersion(apiVersion, kind);
        List<Map<String, Object>> rows = null;

        rows = jdbcTemplate.queryForList("""
                        select count(*) as count from resources_log 
                        where id in (select distinct id from resources_log r                         
                        where api_version = ?
                                and kind = ?
                                and namespace = ?
                                and name = ?)
                                and revision >= ? and revision <= ?
                                and timestamp >= ? and timestamp <= ?
                        """,
                apiVersion,
                kind.toLowerCase(Locale.ROOT),
                namespace.toLowerCase(Locale.ROOT),
                name.toLowerCase(Locale.ROOT),
                start != null ? start : 0,
                end != null ? end : Long.MAX_VALUE,
                from != null ? from : Long.MIN_VALUE,
                to != null ? to : Long.MAX_VALUE);

        var count = Integer.parseInt(rows.getFirst().get("count").toString());

        if (name != null && !name.isEmpty()) {
            rows = jdbcTemplate.queryForList("""
                            select id, api_version, kind, kind_val, namespace, namespace_val, name, name_val, labels, annotations, spec
                            from resources_log 
                            where id in (select distinct id from resources_log r
                            where api_version = ? 
                            and kind = ? 
                            and namespace = ? 
                            and name = ?)
                            and revision >= ? and revision <= ?
                            and timestamp >= ? and timestamp <= ?
                            order by revision desc 
                            LIMIT ? OFFSET ?
                            """,
                    apiVersion,
                    kind.toLowerCase(Locale.ROOT),
                    namespace.toLowerCase(Locale.ROOT),
                    name.toLowerCase(Locale.ROOT),
                    start != null ? start : 0,
                    end != null ? end : Long.MAX_VALUE,
                    from != null ? from : Long.MIN_VALUE,
                    to != null ? to : Long.MAX_VALUE,
                    ceiling(limit),
                    offset
            );
        }
        return matchSelectors(mapResources(rows), selectors, rows.size(), offset, count);
    }

    public void purgeResourceEvents(String apiVersion, String kind, String namespace, String name, long count, long duration) throws Exception {
        var ts = System.currentTimeMillis();

        // return if set to retain always
        if (count < 0 && duration < 0) {
            return;
        }

        // purge all if set to 0 count or 0 duration
        if (count == 0 || duration == 0) {
            jdbcTemplate.update("""
                            delete from resources_log
                            where api_version like ? and kind like ? and namespace like ? and name like ?
                            """,
                    apiVersion,
                    kind.toLowerCase(Locale.ROOT),
                    namespace.toLowerCase(Locale.ROOT),
                    name.toLowerCase(Locale.ROOT)
            );
            return;
        }


        // keep the newest `count` log rows belonging to still-existing resources; delete the rest.
        // The natural key (id, timestamp, revision) is the primary key, so this uses an index
        // rather than a full-table scan over a concat() expression.
        if (count > 0)
            jdbcTemplate.update("""
                            delete from resources_log
                            where api_version like ? and kind like ? and namespace like ? and name like ?
                            and (id, timestamp, revision) not in (
                                select id, timestamp, revision from resources_log r
                                where id in (select distinct id from resources
                                    where api_version like ? and kind like ? and namespace like ? and name like ?)
                                order by timestamp desc
                                limit ?)
                            """,
                    apiVersion,
                    kind.toLowerCase(Locale.ROOT),
                    namespace.toLowerCase(Locale.ROOT),
                    name.toLowerCase(Locale.ROOT),
                    apiVersion,
                    kind.toLowerCase(Locale.ROOT),
                    namespace.toLowerCase(Locale.ROOT),
                    name.toLowerCase(Locale.ROOT),
                    count);

        if (duration > 0)
            jdbcTemplate.update("""
                            delete from resources_log
                            where api_version like ? and kind like ? and namespace like ? and name like ?
                            and timestamp < ?
                            """,
                    apiVersion,
                    kind.toLowerCase(Locale.ROOT),
                    namespace.toLowerCase(Locale.ROOT),
                    name.toLowerCase(Locale.ROOT),
                    ts - duration);
    }

    /**
     * Returns the distinct resource names that have log entries matching the given filters,
     * excluding any names already covered by resource-scoped policies.
     *
     * <p>Used by the two-pass purge algorithm: pass 1 handles resource-scoped rules directly,
     * then pass 2 calls this method to discover remaining (kind-scoped) resources without
     * double-purging those already handled.</p>
     *
     * @param apiVersion  the API version filter (supports SQL LIKE wildcards)
     * @param kind        the kind filter (supports SQL LIKE wildcards)
     * @param namespace   the namespace filter (supports SQL LIKE wildcards)
     * @param excludeNames resource names to exclude (already handled by resource-scoped rules);
     *                     empty list means no exclusions
     * @return distinct resource names with log entries matching the filters
     */
    public List<String> getDistinctLoggedResourceNames(String apiVersion, String kind, String namespace, List<String> excludeNames) {
        if (excludeNames == null || excludeNames.isEmpty()) {
            return jdbcTemplate.queryForList("""
                    select distinct name from resources_log
                    where api_version like ?
                    and kind like ?
                    and namespace like ?
                    """,
                    String.class,
                    apiVersion,
                    kind.toLowerCase(Locale.ROOT),
                    namespace.toLowerCase(Locale.ROOT));
        }

        // Build a NOT IN clause to exclude resource-scoped names from the kind-scoped pass.
        // These names were already purged with their own resource-scoped policies in pass 1.
        var placeholders = String.join(",", excludeNames.stream().map(n -> "?").toList());
        var sql = String.format("""
                select distinct name from resources_log
                where api_version like ?
                and kind like ?
                and namespace like ?
                and name not in (%s)
                """, placeholders);

        var params = new ArrayList<>();
        params.add(apiVersion);
        params.add(kind.toLowerCase(Locale.ROOT));
        params.add(namespace.toLowerCase(Locale.ROOT));
        excludeNames.forEach(n -> params.add(n.toLowerCase(Locale.ROOT)));

        return jdbcTemplate.queryForList(sql, String.class, params.toArray());
    }

    // Compare the annotations that would actually be stored, including deletions. Ignore only
    // the server's modification stamps. A stale revision must still reach optimisticLock.
    private ObjectNode comparableResource(Resource resource, Map<String, Object> annotations) {
        ObjectNode data = objectMapper.valueToTree(resource);
        var effective = annotations == null ? new HashMap<String, Object>() : new HashMap<>(annotations);
        effective.remove(Resource.Annotations.MODIFIED_BY);
        effective.remove(Resource.Annotations.MODIFIED_AT);
        ((ObjectNode) data.get("metadata")).set("annotations", objectMapper.valueToTree(effective));
        return data;
    }

    /** Returns whether storing the source would leave the target unchanged. */
    public boolean isIdempotent(Resource source, Resource target) throws Exception {
        var stored = target.getMetadata().getAnnotations();
        var merged = mergeAnnotations(source.getMetadata().getAnnotations(), stored);
        var idempotent = comparableResource(source, merged).equals(comparableResource(target, stored));

        if (idempotent)
            logger.debug("Idempotent update to resource {}/{} for x-chth-correlation-id {}, no change applied.",
                    Namespace.normalise(source.getMetadata().getNamespace()),
                    source.getMetadata().getName(),
                    ThreadLocalState.headers.get().get(CORRELATION_ID));
        return idempotent;
    }

    public Map<String, Object> indexResource(Resource resource, String verb) throws Exception {
        boolean coordinated = IndexTrust.protectedOperation() && participation != null;
        var rip = coordinated ? writer().policy(resource.getApiVersion(), resource.getKind())
                : resourceRegistry.getResourceLocalCache().getResourceIndexPolicy(resource.getApiVersion(), resource.getKind());
        Map<String, Object> indexes = new HashMap<>();
        if (rip != null) {
            var items = IndexTrust.protectedOperation() && (!coordinated || writer().requireApproval())
                    ? indexTrust.approvedItems(rip) : rip.getSpec().getItems();
            var annotations = new HashMap<String,Object>();
            for (ResourceIndexPolicySpecItem item : items) {
                if (item.getColumn() != null && !item.getColumn().matches("[sifb][0-9]"))
                    throw new BadRequestException("Invalid resource index column");
                try {
                    if (item.getExpression() != null) {
                        var result = resourceOutputTransformerRoutes.transform(
                                String.format("%s(%s)", item.getExpression().getLang(),
                                        item.getExpression().getExpression()),
                                resource, verb);
                        if (item.getColumn() != null) {
                            indexes.put(item.getColumn(), result);
                            if (item.getName() != null) annotations.put(item.getName(), result);
                        }
                    }
                } catch (Exception e) {
                    throw new ResourceIndexingException(
                            String.format("Error occurred while indexing resource '%s' for column %s with name %s. Expression (%s) is -> %s\n Caused by: %s",
                            resource.getMetadata().getName(),
                                    item.getColumn(),item.getName(),
                                    item.getExpression().getLang(),
                                    item.getExpression().getExpression()
                                    ,e.getMessage()
                            ));
                }
                if(!annotations.isEmpty()) Resource.Annotations.setIndexes(resource, annotations);
            }
        }
        if (resource.getMetadata().getAnnotations() == null) resource.getMetadata().setAnnotations(new HashMap<>());
        indexes.put("api_version", resource.getApiVersion());
        indexes.put("kind", resource.getKind().toLowerCase(Locale.ROOT));
        indexes.put("kind_val", resource.getKind());
        indexes.put("namespace", resource.getMetadata().getNamespace().toLowerCase(Locale.ROOT));
        indexes.put("namespace_val", resource.getMetadata().getNamespace());
        indexes.put("name", resource.getMetadata().getName().toLowerCase(Locale.ROOT));
        indexes.put("name_val", resource.getMetadata().getName());
        indexes.put("labels", objectMapper.writeValueAsString(resource.getMetadata().getLabels()).getBytes());
        indexes.put("annotations", objectMapper.writeValueAsString(resource.getMetadata().getAnnotations()).getBytes());
        indexes.put("spec", objectMapper.writeValueAsString(resource.getSpec()).getBytes());
        indexes.put("revision", resource.getMetadata().getAnnotations().get(Resource.Annotations.REVISION));
        indexes.put("state", resource.getMetadata().getAnnotations().get(Resource.Annotations.STATE));
        indexes.put("created_at", resource.getMetadata().getAnnotations().get(Resource.Annotations.CREATED_AT));
        indexes.put("created_by", resource.getMetadata().getAnnotations().get(Resource.Annotations.CREATED_BY));
        indexes.put("modified_at", resource.getMetadata().getAnnotations().get(Resource.Annotations.MODIFIED_AT));
        indexes.put("modified_by", resource.getMetadata().getAnnotations().get(Resource.Annotations.MODIFIED_BY));
        indexes.put("parent", resource.getMetadata().getAnnotations().get(Resource.Annotations.PARENT));
        indexes.put("relations", resource.getMetadata().getAnnotations().get(Resource.Annotations.RELATIONS));
        return indexes;
    }

    public void createWithIndexes(Resource resource) throws Exception {
        write("create", resource, () -> writer().mutate("create", resource.id, () -> insertRow(attemptInput(resource))));
    }

    private int insertRow(Resource resource) throws Exception {
        var indexes = indexResource(resource, "create");
        var cols = String.join(", ", indexes.keySet());
        var marks = String.join(", ", indexes.keySet().stream().map(key -> "?").toArray(String[]::new));
        Object[] values = indexes.keySet().stream().map(indexes::get).toArray(Object[]::new);
        values = ArrayUtils.addAll(new Object[]{resource.id}, values);
        return jdbcTemplate.update(String.format("insert into resources (id, %s) values (?, %s)", cols, marks), values);
    }

    public void updateWithIndexes(Resource resource, String id) throws Exception {
        write("update", resource, () -> writer().mutate("update", id, () -> updateRow(attemptInput(resource), id)));
    }

    private int updateRow(Resource resource, String id) throws Exception {
        var indexes = indexResource(resource, "update");
        var cols = String.join(", ", indexes.keySet().stream().map(key -> key.concat(" = ?")).toArray(String[]::new));
        Object[] values = indexes.keySet().stream().map(indexes::get).toArray(Object[]::new);
        values = ArrayUtils.addAll(values, new Object[]{id});
        return jdbcTemplate.update(String.format("update resources set %s where id = ?", cols), values);
    }

    /**
     * Refreshes a resource's index columns and index annotations from the current index policy. If the resource
     * has changed since the row was read, the newer change is kept and indexed instead. If it has been deleted,
     * nothing happens.
     *
     * @param row the resource's row, which may be out of date
     * @throws ResourceIndexingException if an index expression fails, or the resource keeps changing
     * @throws Exception                 if the row can't be read or written
     */
    public void reIndex(Map<String, Object> row) throws Exception {
        writer().internal("reindex", (String) row.get("api_version"), (String) row.get("kind_val"),
                (String) row.get("namespace_val"), (String) row.get("name_val"), () -> {
                    doReIndex(row);
                    return null;
                });
    }

    private void doReIndex(Map<String, Object> row) throws Exception {
        var id = row.get("id");
        for (var attempt = 0; attempt < REINDEX_ATTEMPTS; attempt++) {
            if (reIndexIfUnchanged(row)) return;
            var rows = jdbcTemplate.queryForList("select id, " + String.join(", ", SOURCE_COLUMNS) + " from resources where id = ?", id);
            if (rows.isEmpty()) return;
            row = rows.getFirst();
        }
        throw new ResourceIndexingException(String.format("Resource %s/%s/%s (%s) was not re-indexed, as it changed during each of %d attempts",
                row.get("api_version"), row.get("kind_val"), row.get("namespace_val"), row.get("name_val"), REINDEX_ATTEMPTS));
    }

    /**
     * Writes a row back with new index values, only if the stored row still has the values they were worked out from.
     * The revision can't tell, because some saves don't change it. No lock is held while the index expressions run,
     * as they may use the database themselves.
     *
     * @return whether the row was written
     */
    private boolean reIndexIfUnchanged(Map<String, Object> row) throws Exception {
        var indexes = indexResource(mapRowToResource(row), "update");
        var values = new ArrayList<>(indexes.values());
        values.add(row.get("id"));
        SOURCE_COLUMNS.forEach(column -> values.add(row.get(column)));
        return writer().mutate("reindex", (String) row.get("id"), () ->
                jdbcTemplate.update(String.format("update resources set %s = ? where id = ? and %s is not distinct from ?",
                String.join(" = ?, ", indexes.keySet()),
                String.join(" is not distinct from ? and ", SOURCE_COLUMNS)), values.toArray())) > 0;
    }

    public void optimisticLock(Resource source, Resource target) throws Exception {
        if (source.getMetadata().getAnnotations() != null && target.getMetadata().getAnnotations() != null) {
            if (StringUtils.isNotEmpty(Resource.Annotations.getString(source, Resource.Annotations.REVISION)) &&
                    StringUtils.isNotEmpty(Resource.Annotations.getString(target, Resource.Annotations.REVISION))) {
                if (Long.parseLong(Resource.Annotations.getString(source, Resource.Annotations.REVISION)) < Long.parseLong(Resource.Annotations.getString(target, Resource.Annotations.REVISION))) {
                    var err = String.format("Optimistic lock failed for update of resource %s/%s, for x-chth-correlation-id %s, latest revision is %s",
                            Namespace.sqlise(source.getMetadata().getNamespace()),
                            source.getMetadata().getName(),
                            ThreadLocalState.headers.get().get(CORRELATION_ID),
                            target.getMetadata().getAnnotations().get(Resource.Annotations.REVISION));
                    logger.error(err);
                    throw new ConflictException(err);
                }
            }
        }
    }

    public String sha256(Object object) throws JacksonException {
        var str = objectMapper.writeValueAsString(object);
        return sha256(str);
    }


    protected int ceiling(int number) {
        return Math.min(number, this.queryLimit);
    }

    protected String getSubject() {
        var subject = ThreadLocalState.headers.get().get(IAM_AUTH_SUBJECT);
        var cryptograph = ThreadLocalState.headers.get().get(IAM_CRYPTOGRAPH);
        return StringUtils.isNotEmpty(cryptograph) ? cryptograph : subject;
    }

    protected String getOrderByClause(ResourceSelectors resourceSelectors) throws Exception {
        return getOrderByClause(resourceSelectors, null);
    }

    protected String getOrderByClause(ResourceSelectors resourceSelectors, String kind) throws Exception {
        var resourceLocalCache = resourceRegistry.getResourceLocalCache();
        var clause = " order by api_version, kind, namespace, name";
        if (ObjectUtils.isEmpty(resourceSelectors)) return clause;
        var sorts = resourceSelectors.getSorts();
        List<String> parts = new ArrayList<>();
        if (ObjectUtils.isEmpty(sorts)) return clause;
        for (var sort : sorts) {
            if (ObjectUtils.isNotEmpty(sort)) {
                var split = sort.split(" ");
                var col = split.length > 0 ? split[0] : sort.toLowerCase();
                switch (col.trim()) {
                    case "api_version", "namespace", "kind", "name", "state", "revision", "created_at", "created_by",
                         "modified_at", "modified_by" -> col = col;
                    default -> {
                        col = resourceLocalCache.getResourceIndexPolicyColumn(kind, col);
                        col = col != null ? col.trim().toLowerCase() : col;
                    }
                }
                var direction = split.length > 1 ? split[1] : "asc";
                if (direction.toLowerCase().startsWith("asc")) direction = "asc";
                if (direction.toLowerCase().startsWith("desc")) direction = "desc";
                if (!direction.toLowerCase().startsWith("desc") && !direction.toLowerCase().startsWith("asc"))
                    throw new BadRequestException(String.format("Invalid order by clause for %s %s", col, direction));
                if (col != null && col.trim().length() > 0) parts.add(String.format("%s %s", col, direction));
            }
        }
        if (parts.isEmpty()) throw new BadRequestException("Unknown sort field: " + String.join(", ", sorts));
        clause = " order by " + String.join(", ", parts);
        return clause;
    }

    protected String getWhereClauseConditions(ResourceSelectors resourceSelectors) throws Exception {
        return getWhereClauseConditions(resourceSelectors, null);
    }

    protected String getWhereClauseConditions(ResourceSelectors resourceSelectors, String kind) throws Exception {
        var resourceLocalCache = resourceRegistry.getResourceLocalCache();
        var clause = "";
        if (ObjectUtils.isEmpty(resourceSelectors)) return clause;
        var filterStrings = resourceSelectors.getFilters();
        if (ObjectUtils.isEmpty(filterStrings)) return clause;
        List<String> filters = splitLabelSelectorStrings(filterStrings);

        if (ObjectUtils.isEmpty(filters)) return clause;
        for (var filter : filters) {
            if (ObjectUtils.isNotEmpty(filter)) {
                if (filter.contains("==")) {
                    var parts = filter.split("==");
                    var col = getIndexColumnName(kind, parts[0]);
                    clause = clause + (parts.length == 2 ? " and " + col + " = ?" : "");
                } else if (filter.contains("!=")) {
                    var parts = filter.split("!=");
                    var col = getIndexColumnName(kind, parts[0]);
                    clause = clause + (parts.length == 2 ? " and " + col + " <> ?" : "");
                } else if (filter.contains("<>")) {
                    var parts = filter.split("<>");
                    var col = getIndexColumnName(kind, parts[0]);
                    clause = clause + (parts.length == 2 ? " and " + col + " <> ?" : "");
                } else if (filter.contains(">=")) {
                    var parts = filter.split(">=");
                    var col = getIndexColumnName(kind, parts[0]);
                    clause = clause + (parts.length == 2 ? " and " + col + " >= ?" : "");
                } else if (filter.contains("<=")) {
                    var parts = filter.split("<=");
                    var col = getIndexColumnName(kind, parts[0]);
                    clause = clause + (parts.length == 2 ? " and " + col + " <= ?" : "");
                } else if (filter.contains(">")) {
                    var parts = filter.split(">");
                    var col = getIndexColumnName(kind, parts[0]);
                    clause = clause + (parts.length == 2 ? " and " + col + " > ?" : "");
                } else if (filter.contains("<")) {
                    var parts = filter.split("<");
                    var col = getIndexColumnName(kind, parts[0]);
                    clause = clause + (parts.length == 2 ? " and " + col + " < ?" : "");
                } else if (filter.contains("=")) {
                    var parts = filter.split("=");
                    var col = getIndexColumnName(kind, parts[0]);
                    clause = clause + (parts.length == 2 ? " and " + col + " = ?" : "");
                } else if (filter.contains(" notin ")) {
                    var parts = filter.split(" notin ");
                    var col = getIndexColumnName(kind, parts[0]);
                    var set = set(parts[1]);
                    var marks = new String[set.length];
                    Arrays.fill(marks, "?");
                    clause = clause + (parts.length == 2 ? " and " + col + " not in (" + String.join(", ", marks) + ")" : "");
                } else if (filter.contains(" not in ")) {
                    var parts = filter.split(" not in ");
                    var col = getIndexColumnName(kind, parts[0]);
                    var set = set(parts[1]);
                    var marks = new String[set.length];
                    Arrays.fill(marks, "?");
                    clause = clause + (parts.length == 2 ? " and " + col + " not in (" + String.join(", ", marks) + ")" : "");
                } else if (filter.contains(" in ")) {
                    var parts = filter.split(" in ");
                    var col = getIndexColumnName(kind, parts[0]);
                    var set = set(parts[1]);
                    var marks = new String[set.length];
                    Arrays.fill(marks, "?");
                    clause = clause + (parts.length == 2 ? " and " + col + " in (" + String.join(", ", marks) + ")" : "");
                } else if (filter.contains(" notlike ")) {
                    var parts = filter.split(" notlike ");
                    var col = getIndexColumnName(kind, parts[0]);
                    clause = clause + (parts.length == 2 ? " and " + col + " not like ?" : "");
                } else if (filter.contains(" not like ")) {
                    var parts = filter.split(" not like ");
                    var col = getIndexColumnName(kind, parts[0]);
                    clause = clause + (parts.length == 2 ? " and " + col + " not like ?" : "");
                } else if (filter.contains(" like ")) {
                    var parts = filter.split(" like ");
                    var col = getIndexColumnName(kind, parts[0]);
                    clause = clause + (parts.length == 2 ? " and " + col + " like ?" : "");
                }
            }
        }
        return clause;
    }

    protected String getIndexColumnName(String kind, String name) throws Exception {
        var resourceLocalCache = resourceRegistry.getResourceLocalCache();
        var col = name;
        switch (name.trim()) {
            case "api_version", "namespace", "kind", "name", "state", "revision", "created_at", "created_by",
                 "modified_at", "modified_by", "parent", "relations" -> col = name;
            default -> {
                var ckind = resourceRegistry.getCanonicalKind(kind);
                col = resourceLocalCache.getResourceIndexPolicyColumn(ckind, name.trim());
                if (col == null) throw new BadRequestException(String.format("Unknown index column: %s for kind %s (%s).", name.trim(), kind, ckind));
            }
        }
        return col;
    }

    protected Object[] getWhereClauseVariables(ResourceSelectors resourceSelectors) throws Exception {
        return getWhereClauseVariables(resourceSelectors, null);
    }

    protected Object[] getWhereClauseVariables(ResourceSelectors resourceSelectors, String kind) throws Exception {
        List<Object> variables = new ArrayList<>();
        if (ObjectUtils.isEmpty(resourceSelectors)) return variables.toArray();
        var filterStrings = resourceSelectors.getFilters();
        if (ObjectUtils.isEmpty(filterStrings)) return variables.toArray();
        List<String> filters = splitLabelSelectorStrings(filterStrings);

        if (ObjectUtils.isEmpty(filters)) return variables.toArray();

        for (var filter : filters) {
            if (ObjectUtils.isNotEmpty(filter)) {
                if (filter.contains("==")) {
                    var parts = filter.split("==");
                    addVariableForFilter(variables, parts, kind);
                } else if (filter.contains("!=")) {
                    var parts = filter.split("!=");
                    addVariableForFilter(variables, parts, kind);
                } else if (filter.contains("<>")) {
                    var parts = filter.split("<>");
                    addVariableForFilter(variables, parts, kind);
                } else if (filter.contains(">=")) {
                    var parts = filter.split(">=");
                    addVariableForFilter(variables, parts, kind);
                } else if (filter.contains("<=")) {
                    var parts = filter.split("<=");
                    addVariableForFilter(variables, parts, kind);
                } else if (filter.contains("=")) {
                    var parts = filter.split("=");
                    addVariableForFilter(variables, parts, kind);
                } else if (filter.contains(">")) {
                    var parts = filter.split(">");
                    addVariableForFilter(variables, parts, kind);
                } else if (filter.contains("<")) {
                    var parts = filter.split("<");
                    addVariableForFilter(variables, parts, kind);
                } else if (filter.contains(" notin ")) {
                    var parts = filter.split(" notin ");
                    addSetVariableForFilter(variables, parts, kind);
                } else if (filter.contains(" not in ")) {
                    var parts = filter.split(" not in ");
                    addSetVariableForFilter(variables, parts, kind);
                } else if (filter.contains(" in ")) {
                    var parts = filter.split(" in ");
                    addSetVariableForFilter(variables, parts, kind);
                } else if (filter.contains(" notlike ")) {
                    var parts = filter.split(" notlike ");
                    addVariableForFilter(variables, parts, kind);
                } else if (filter.contains(" not like ")) {
                    var parts = filter.split(" not like ");
                    addVariableForFilter(variables, parts, kind);
                } else if (filter.contains(" like ")) {
                    var parts = filter.split(" like ");
                    addVariableForFilter(variables, parts, kind);
                }
            }
        }
        return variables.toArray();
    }

    private void addVariableForFilter(List<Object> variables, String[] parts, String kind) throws Exception {
        var resourceLocalCache = resourceRegistry.getResourceLocalCache();
        if (parts.length == 2) {
            switch (parts[0].trim()) {
                case "api_version", "namespace", "kind", "name", "state", "created_by", "modified_by", "parent", "relations" -> variables.add(parts[1]);
                case "revision", "created_at", "modified_at" ->
                        variables.add(Long.parseLong(parts[1].trim()));
                default -> {
                    var col = resourceLocalCache.getResourceIndexPolicyColumn(kind, parts[0]);
                    if (col == null)
                        throw new BadRequestException(String.format("Unknown index column: %s.", parts[0]));
                    if (col.startsWith("s")) variables.add(parts[1]);
                    if (col.startsWith("i")) variables.add(Long.parseLong(parts[1].trim()));
                    if (col.startsWith("b")) variables.add(Boolean.parseBoolean(parts[1].trim()));
                    if (col.startsWith("f")) variables.add(Float.parseFloat(parts[1].trim()));
                }
            }
        }
    }

    private void addSetVariableForFilter(List<Object> variables, String[] parts, String kind) throws Exception {
        var resourceLocalCache = resourceRegistry.getResourceLocalCache();
        if (parts.length == 2) {
            var set = set(parts[1]);
            switch (parts[0].trim()) {
                case "api_version", "namespace", "kind", "name", "state", "created_by", "modified_by", "parent", "relations" -> variables.addAll(Arrays.asList(set));
                case "revision", "created_at", "modified_at" -> {
                    for (String variable : set) variables.add(Long.parseLong(variable));
                }
                default -> {
                    var col = resourceLocalCache.getResourceIndexPolicyColumn(kind, parts[0]);
                    if (col == null)
                        throw new BadRequestException(String.format("Unknown index column: %s.", parts[0]));
                    if (col.startsWith("s")) variables.addAll(Arrays.asList(set));
                    if (col.startsWith("i")) for (String variable : set) variables.add(Long.parseLong(variable));
                    if (col.startsWith("b")) for (String variable : set) variables.add(Boolean.parseBoolean(variable));
                    if (col.startsWith("f")) for (String variable : set) variables.add(Float.parseFloat(variable));
                }
            }
        }
    }
}
