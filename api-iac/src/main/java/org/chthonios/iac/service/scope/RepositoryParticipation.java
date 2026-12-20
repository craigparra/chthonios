package org.chthonios.iac.service.scope;

import java.util.*;
import java.util.concurrent.Callable;
import org.chthonios.iac.conf.ScopeReadiness;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.model.core.*;
import org.chthonios.iac.service.ResourceLocalCache;
import org.chthonios.iac.service.scope.ScopePredicate.Scalar;
import org.chthonios.iac.service.publication.ExplicitPublisher;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAC;
import static org.chthonios.iac.service.scope.ScopeTypes.require;
import static org.chthonios.iac.service.scope.ScopeCatalog.DECLARATIONS;

/** The public (Java only) bridge between service/controller calls and the private scope transaction. */
@Component
public final class RepositoryParticipation {
    private static final String API = "iac.chthonios.org/v1";
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();
    private final ScopeCoordinator coordinator;
    private final ScopeCatalog catalog;
    private final ScopeMaintenance maintenance;
    private final ScopeAuthority authority;
    private final JdbcTemplate jdbc;
    private final ResourceLocalCache cache;
    @org.springframework.beans.factory.annotation.Autowired
    private ScopeDeclarations declarations;
    final ConditionalCommit conditional;

    RepositoryParticipation(ScopeCoordinator coordinator, ScopeCatalog catalog, ScopeMaintenance maintenance, ScopeAuthority authority,
                            @Qualifier(JDBC_TEMPLATE_IAC) JdbcTemplate jdbc, ResourceLocalCache cache, ConditionalCommit conditional) {
        this.conditional = Objects.requireNonNull(conditional);
        this.coordinator = coordinator;
        this.catalog = catalog;
        this.maintenance = maintenance;
        this.authority = authority;
        this.jdbc = jdbc;
        this.cache = cache;
        coordinator.attach(this);
    }

    /** RBAC-only operations. No new action endpoints are exposed by these grants. */
    public static boolean internalPermission(String version, String kind, String verb) {
        return "reindex".equals(verb)
                || "store".equals(verb) && ScopeCatalog.administrative(new TypeKey(version, kind));
    }

    /** Refuses to move a scope declaration. */
    public static void checkMove(String version, String kind) throws BadRequestException {
        if (API.equals(version) && DECLARATIONS.contains(kind.toLowerCase(Locale.ROOT))) {
            throw new BadRequestException("Scope declarations cannot be moved");
        }
    }

    /** Requires permission to move a resource at both its old and new address. */
    public void authorizeMove(String version, String kind, String namespace, String name,
                              String toNamespace, String toName) throws Exception {
        coordinator.current();
        var type = new TypeKey(version, kind);
        authority.administer(new Address(type, namespace, name), "move");
        authority.administer(new Address(type, toNamespace, toName), "move");
    }

    // Only a plain writer entering from outside may use legacy producers. Explicit
    // scope operations, including an outer token or recovery, never take this path.
    private record Legacy() implements TransactionSynchronization {}

    /** Returns whether any scope or scope policy is configured. */
    boolean configured() {
        return ScopeReadiness.configured(jdbc);
    }

    /**
     * Returns whether index values must come from approved expressions, as they must for conditional changes or when
     * scopes are configured.
     */
    public boolean requireApproval() {
        var operation = coordinator.current();
        return !TransactionSynchronizationManager.getSynchronizations().contains(new Legacy())
                || operation.requests().stream().anyMatch(request -> request.token().isPresent()) || configured();
    }

    /** An aggregate request has no single address. Each effective target is still recorded below. */
    public <T> T run(String verb, String version, String kind, String namespace, String name,
                     boolean preview, Callable<T> work) throws Exception {
        var parent = coordinator.active();
        var id = parent == null ? UUID.randomUUID().toString()
                : parent.request().operationId() + "/" + parent.requestCount();
        var target = kind == null ? null
                : new Address(new TypeKey(version, kind), namespace, Objects.toString(name, ""));
        var request = new Request(id, verb, target, Optional.empty(), preview || ExplicitPublisher.isPreview()
                || parent != null && parent.request().preview());
        return coordinator.run(request, () -> {
            if (parent == null && !configured()) {
                TransactionSynchronizationManager.registerSynchronization(new Legacy());
            }
            return work.call();
        });
    }

    /** Called by controllers and repository methods. A nested SQL operation is
     * part of its caller's request. A caught failure must still abort that caller. */
    public <T> T internal(String verb, String version, String kind, String namespace, String name,
                          Callable<T> work) throws Exception {
        var outer = coordinator.active();
        if (outer == null) return run(verb, version, kind, namespace, name, false, work);
        try {
            if (outer.protectedWrite() && kind != null) {
                var target = new Address(new TypeKey(version, kind), namespace, Objects.toString(name, ""));
                var action = new Request(outer.request().operationId(), verb, target, Optional.empty(), outer.request().preview());
                if (outer.includeInternal(action)) conditional.preflight(outer, action);
            }
            return work.call();
        } catch (Exception | Error failure) {
            outer.rollback();
            throw failure;
        }
    }

    /** A protected preview must take the same SQL path and roll it back. */
    public boolean stagePreview() {
        var op = coordinator.current();
        return op.request().preview() && op.protectedWrite();
    }

    /** Returns whether a scope operation is active. */
    public boolean active() { return coordinator.active() != null; }

    /** Work that runs after the transaction commits. */
    @FunctionalInterface
    public interface AfterCommit { void run() throws Exception; }

    /** Runs a callback after the active operation commits. */
    public void defer(Runnable callback) { coordinator.current().defer(callback::run); }

    /** For effects shared by server calls and standalone SDK callers. */
    public static boolean deferIfCoordinated(AfterCommit callback) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            for (var sync : TransactionSynchronizationManager.getSynchronizations()) {
                if (sync instanceof ScopeOperation operation) {
                    operation.defer(callback);
                    return true;
                }
            }
        }
        return false;
    }

    /** Take a new mutable image for each attempt, preserving private identity
     * and the scope of untyped global resources across JSON conversion. */
    public static Resource detach(tools.jackson.databind.ObjectMapper mapper, Resource input) {
        var copy = mapper.convertValue(input, input.getClass());
        copy.setId(input.getId());
        if (input.getMetadata() instanceof GlobalMetadata global && !(copy.getMetadata() instanceof GlobalMetadata))
            copy.setMetadata(mapper.convertValue(global, GlobalMetadata.class));
        return copy;
    }

    /** Two unique address lookups. Neither a pre-transaction cache nor a stale
     * client index annotation is authoritative about an index policy. */
    public ResourceIndexPolicy policy(String version, String kind) {
        coordinator.current();
        var qualified = ResourceLocalCache.qualifiedResourceIndexPolicyName(version, kind);
        for (String name : List.of(qualified, kind)) {
            var rows = jdbc.queryForList("""
                    select name_val,spec from resources where api_version=? and kind='resourceindexpolicy'
                    and namespace='' and name=?
                    """, API, name.toLowerCase(Locale.ROOT));
            if (rows.isEmpty()) continue;
            var row = rows.getFirst();
            var spec = JSON.readValue((byte[]) row.get("spec"), ResourceIndexPolicySpec.class);
            if (spec.getApiVersion() != null && !spec.getApiVersion().isEmpty()) {
                if (!version.equals(spec.getApiVersion())) continue;
            } else if (name.equals(qualified) && !API.equals(version)) continue;
            var policy = new ResourceIndexPolicy();
            policy.setKind("ResourceIndexPolicy");
            policy.setApiVersion(API);
            policy.setMetadata(new GlobalMetadata((String) row.get("name_val")));
            policy.setSpec(spec);
            return policy;
        }
        return null;
    }

    /** Validate the transaction-current policy even if no row yet uses it. */
    Map<String,Scalar> indexFields(TypeKey key, IndexTrust trust, ScopeLimits limits) {
        var policy = policy(key.apiVersion(),key.kind());
        require(policy!=null,"Missing index policy");
        var result = new HashMap<String,Scalar>();
        var columns = new HashSet<String>();
        var items = trust.approvedItems(policy);
        require(items.size()<=limits.getWork(),"Index producer limit");
        for (var item : items) {
            String column = item.getColumn();
            if (column==null) continue;
            require(column.matches("[sifb][0-9]") && columns.add(column),"Invalid index column");
            Scalar scalar = switch (column.charAt(0)) {
                case 's' -> Scalar.STRING;
                case 'b' -> Scalar.BOOLEAN;
                default -> Scalar.NUMBER;
            };
            require(result.put(item.getName(),scalar)==null,"Duplicate index field");
        }
        return result;
    }

    /** Read the values the database actually stored (including typed SQL nulls).
     * The same projection is used on both sides of a transition and by recovery. */
    static Image stored(Map<String,Object> row) {
        return stored(row, Map.of());
    }

    private static Image stored(Map<String,Object> row, Map<String,JsonNode> indexes) {
        String version = (String) row.get("api_version");
        String kind = (String) row.get("kind_val");
        var address = new Address(new TypeKey(version, kind), (String) row.get("namespace_val"), (String) row.get("name_val"));
        var body = JSON.createObjectNode().put("apiVersion", version).put("kind", kind);
        var metadata = body.putObject("metadata").put("name", (String) row.get("name_val"))
                .put("namespace", (String) row.get("namespace_val"));
        for (var field : List.of("labels", "annotations", "spec")) {
            if (row.get(field) instanceof byte[] bytes) {
                (field.equals("spec") ? body : metadata).set(field, JSON.readTree(bytes));
            }
        }
        return new Image((String) row.get("id"), address, body, indexes);
    }

    /** Converts a database row to the form that scopes read, with its index values. */
    Image image(Map<String,Object> row) {
        var indexes = new HashMap<String,JsonNode>();
        var policy = policy((String) row.get("api_version"), (String) row.get("kind_val"));
        if (policy != null) {
            for (var item : policy.getSpec().getItems()) {
                if (item.getName() == null || item.getExpression() == null || item.getColumn() == null) continue;
                var column = item.getColumn();
                if (!column.matches("[sifb][0-9]") || !row.containsKey(column)) {
                    if (requireApproval()) throw new IllegalStateException("Invalid scope index column");
                    continue;
                }
                indexes.put(item.getName(), JSON.valueToTree(row.get(column)));
            }
        }
        return stored(row, indexes);
    }

    private Optional<Image> read(String id) {
        coordinator.current();
        return jdbc.queryForList("select * from resources where id=?", id).stream().findFirst().map(this::image);
    }

    /** Runs a change to one row, and captures the resource before and after it if it changed. */
    public int mutate(String verb, String id, Callable<Integer> sql) throws Exception {
        var before = read(Objects.requireNonNull(id));
        int rows = sql.call();
        if (rows != 0) {
            var after = read(id);
            if (!before.equals(after)) capture(new Change(verb, before, after));
        }
        return rows;
    }

    /** Records a change and applies it to the scope catalogue. */
    void capture(Change change) throws Exception {
        var operation = coordinator.current();
        operation.record(change);
        // Before anything below can read the schemas or kinds that this change replaces.
        change.before().ifPresent(this::forget);
        change.after().ifPresent(this::forget);
        boolean declaration = java.util.stream.Stream.concat(change.before().stream(), change.after().stream())
                .anyMatch(image -> ScopeCatalog.administrative(image.address().type()));
        if (declaration && declarations == null) throw new BadRequestException("Unavailable scope admission");
        catalog.apply(declaration ? declarations.compile(change, this) : change);
        change.before().ifPresent(old -> invalidate(old, "delete"));
        change.after().ifPresent(next -> invalidate(next, "update"));
    }

    private void forget(Image image) {
        var type = image.address().type();
        TypeRevision.of(type.apiVersion(), type.kind()).ifPresent(list -> {
            if (coordinator.current().changeList(list)) list.raise(jdbc);
            cache.onUncommittedChange(list);
        });
    }

    private void invalidate(Image image, String verb) {
        var key = image.address();
        var resource = new Resource(key.type().apiVersion(), key.type().kind(),
                JSON.treeToValue(image.body().path("metadata"), ResourceMetadata.class));
        coordinator.current().invalidate(() -> cache.onChange(resource, verb));
    }

    /** Updates the contents of scopes for every change in an operation. */
    void flush(ScopeOperation operation) {
        // Active membership and durable catch-up are part of the same commit.
        maintenance.apply(operation);
    }
}
