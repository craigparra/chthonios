package org.chthonios.iac.service.scope;

import java.util.*;
import java.util.concurrent.Callable;
import java.util.stream.Stream;
import org.chthonios.iac.service.ResourceLocalCache;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.POJONode;
import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAC;
import static org.chthonios.iac.service.scope.ScopeDefinition.*;
import static org.chthonios.iac.service.scope.ScopeTypes.require;

/** Stores compiled scopes, grants and policies. */
@Component
final class ScopeCatalog {
    static final TypeKey SCOPE = new TypeKey("iac.chthonios.org/v1", "ResourceScope");
    private static final TypeKey BINDING = new TypeKey(SCOPE.apiVersion(), "ResourceScopeBinding");

    static final TypeKey POLICY = new TypeKey(SCOPE.apiVersion(), "ResourceScopePolicy");
    static final TypeKey POLICY_BINDING = new TypeKey(SCOPE.apiVersion(), "ResourceScopePolicyBinding");

    static final Set<String> DECLARATIONS = Set.of("resourcescope", "resourcescopebinding",
            "resourcescopepolicy", "resourcescopepolicybinding");

    /** Returns whether a type is one of the scope declarations. */
    static boolean administrative(TypeKey type) {
        return SCOPE.apiVersion().equals(type.apiVersion()) && DECLARATIONS.contains(type.kind().toLowerCase(Locale.ROOT));
    }

    // Closed private persistence format for compiled definitions, independent of the native DTOs.
    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME)
    @JsonSubTypes({@JsonSubTypes.Type(Select.class), @JsonSubTypes.Type(Union.class),
            @JsonSubTypes.Type(Intersection.class), @JsonSubTypes.Type(Exclusion.class),
            @JsonSubTypes.Type(Reference.class)})
    private interface Operations {}
    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME)
    @JsonSubTypes({@JsonSubTypes.Type(QualifiedName.class), @JsonSubTypes.Type(IndexedValue.class)})
    private interface Ends {}
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .addMixIn(Operation.class, Operations.class).addMixIn(ReferenceEnd.class, Ends.class).build();

    private final JdbcTemplate jdbc;
    private final ScopeGraph graph;
    private final ScopeAuthority authority;
    private final ScopeCoordinator coordinator;
    private final ScopeFences fences;
    private final ScopeLimits limits;
    @Autowired
    private IndexTrust trust = new IndexTrust();

    ScopeCatalog(@Qualifier(JDBC_TEMPLATE_IAC) JdbcTemplate jdbc, ScopeGraph graph, ScopeAuthority authority,
                 ScopeCoordinator coordinator, ScopeFences fences, ScopeLimits limits) {
        this.jdbc = jdbc;
        this.graph = graph;
        this.authority = authority;
        this.coordinator = coordinator;
        this.fences = fences;
        this.limits = limits;
    }

    /** On deployment only, visit producer-dependent roots in bounded pages under the configuration fence. */
    @EventListener(ContextRefreshedEvent.class)
    void checkProducers() {
        var transaction = new TransactionTemplate(
                new JdbcTransactionManager(jdbc.getDataSource()));
        transaction.executeWithoutResult(status -> {
            fences.acquire(Set.of());
            fences.readiness.initialize();
            new PolicyAliases(jdbc, limits).initialize();
            String version = trust.fingerprint();
            if (jdbc.update("update scope_runtime set producer_version=? where singleton=1 and producer_version<>?",
                    version, version) == 0) return;
            UUID cursor = null;
            while (true) {
                var page = cursor == null
                        ? jdbc.queryForList("select distinct instance from scope_producer order by instance limit ?",
                                UUID.class, limits.getPage())
                        : jdbc.queryForList("select distinct instance from scope_producer where instance>? order by instance limit ?",
                                UUID.class, cursor, limits.getPage());
                if (page.isEmpty()) break;
                page.forEach(this::invalidate);
                cursor = page.getLast();
            }
        });
    }

    private void producerChanged(Change change) {
        var names = new HashSet<String>();
        for (var image : Stream.concat(change.before().stream(), change.after().stream()).toList()) {
            var type = image.address().type();
            if (!SCOPE.apiVersion().equals(type.apiVersion()) || !"ResourceIndexPolicy".equalsIgnoreCase(type.kind())) continue;
            String name = image.address().name();
            String version = image.body().path("spec").path("apiVersion").asString("");
            if (version.isEmpty()) version = SCOPE.apiVersion();
            names.add(name.toLowerCase(Locale.ROOT));
            names.add(ResourceLocalCache.qualifiedResourceIndexPolicyName(version, name)
                    .toLowerCase(Locale.ROOT));
        }
        if (names.isEmpty()) return;
        fences.acquire(Set.of());
        var roots = new HashSet<UUID>();
        for (var name : names) {
            roots.addAll(jdbc.queryForList("select instance from scope_producer where policy_name=? limit ?",
                    UUID.class, name, limits.getWork() + 1L));
            require(roots.size() <= limits.getWork(), "Scope producer fan-out limit");
        }
        for (UUID id : graph.affected(roots)) {
            ScopeStore.invalidate(jdbc,id);
        }
    }

    /** Returns a scope's address with its kind in canonical form. Refuses any other type. */
    static Address canonical(Address key) {
        ScopeTypes.exact(key.name());
        require(SCOPE.apiVersion().equals(key.type().apiVersion()) && SCOPE.kind().equalsIgnoreCase(key.type().kind()),
                "Expected qualified ResourceScope");
        return new Address(SCOPE, key.namespace(), key.name());
    }

    private <T> T edit(Callable<T> work) throws Exception {
        var operation = coordinator.current();
        try {
            fences.readiness.requireCompatibleWriters();
            operation.editing(ScopeOperation.Edit.DECLARATION);
            fences.acquire(Set.of());
            return work.call();
        } catch (Exception | Error failure) {
            operation.rollback();
            throw failure;
        }
    }

    private Optional<Stamp> find(Address key) { return find(key, null); }

    private Optional<Stamp> find(Address key, WorkBudget work) {
        return jdbc.query("""
                select instance,definition,active_generation,revision from scope_instance
                where api_version=? and kind=? and namespace=? and name=?
                """, (rs, i) -> new Stamp(key, rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                rs.getObject(3, UUID.class), rs.getObject(4, UUID.class)),
                key.type().apiVersion(), key.type().kind(), key.namespace(), key.name()).stream().findFirst()
                .map(stamp -> ScopeStore.checked(jdbc, stamp, work));
    }

    /** Internal identity only. Null generation means no active collection. */
    Stamp stamp(Address key) {
        return stamp(key, null);
    }

    /** Returns the current stamp of a scope. Fails when it is unavailable. */
    Stamp stamp(Address key, WorkBudget work) {
        return find(canonical(key), work).orElseThrow(() -> new IllegalArgumentException("Unavailable scope input"));
    }

    /** Authorise every named endpoint before looking up any identity. */
    private List<Stamp> resolve(List<Address> inputs) throws Exception {
        var endpoints = inputs.stream().map(ScopeCatalog::canonical).toList();
        authority.discover(endpoints);
        var stamps = new ArrayList<Stamp>();
        for (Address endpoint : endpoints) stamps.add(find(endpoint).orElseThrow(ScopeAuthority::unavailable));
        return stamps;
    }

    /** Returns the current stamp of a scope by its ID. */
    Stamp stamp(UUID instance) { return stamp(authority.address(instance)); }
    /** Returns the current stamp of a scope by its ID, charging the work to a budget. */
    Stamp stamp(UUID instance, WorkBudget work) { return stamp(authority.address(instance), work); }

    /** Returns the compiled definition of a scope. */
    ScopeDefinition definition(UUID instance) {
        String compiled = jdbc.queryForObject("select compiled from scope_definition where instance=?", String.class, instance);
        return JSON.readValue(compiled, ScopeDefinition.class);
    }

    /** Returns whether a scope's inputs are all permitted. */
    boolean eligible(UUID instance) {
        return jdbc.queryForObject("select eligible from scope_definition where instance=?", Boolean.class, instance);
    }

    // Synthetic configuration images carry trusted compiled objects in memory.
    // Never interpret arbitrary JSON fields as a compiled plan.
    private record Compiled(ScopeDefinition definition, boolean acrossNamespaces) {}

    /** Wraps a compiled scope in the form that changes carry. */
    static Image compiled(Address key, ScopeDefinition definition, boolean acrossNamespaces) {
        return new Image(key.name(), canonical(key), new POJONode(new Compiled(definition, acrossNamespaces)), Map.of());
    }

    /** Wraps a grant in the form that changes carry. The binding must be in the source's namespace. */
    static Image binding(Address key, ScopeGrant grant) {
        require(key.type().equals(BINDING), "Expected qualified ResourceScopeBinding");
        var address = new Address(BINDING, key.namespace(), key.name());
        require(address.namespace().equals(canonical(grant.source()).namespace()), "Expected source ownership");
        return new Image(key.name(), address, new POJONode(grant), Map.of());
    }

    /** Returns the index of scope policies. */
    PolicyIndex policies() { return new PolicyIndex(jdbc, limits, coordinator, authority); }

    /** Returns a policy or binding address with its kind in canonical form. */
    static Address policyAddress(Address key, TypeKey type) {
        require(type.apiVersion().equals(key.type().apiVersion()) && type.kind().equalsIgnoreCase(key.type().kind()),
                "Expected qualified " + type.kind());
        ScopeTypes.exact(key.name());
        return new Address(type, key.namespace(), key.name());
    }

    /** Wraps a scope policy in the form that changes carry. */
    static Image policy(Address key, ScopePolicy policy) {
        return new Image(key.name(), policyAddress(key, POLICY), new POJONode(policy), Map.of());
    }

    /** Wraps a policy binding in the form that changes carry. */
    static Image policyBinding(Address key, ScopePolicy.Binding binding) {
        return new Image(key.name(), policyAddress(key, POLICY_BINDING), new POJONode(binding), Map.of());
    }

    /**
     * Applies a change to the catalogue, whether to a scope declaration or an ordinary resource. Scope declarations
     * cannot move.
     */
    void apply(Change change) throws Exception {
        var op = coordinator.current();
        var image = change.after().or(change::before).orElseThrow();
        var key = image.address();
        require(change.before().stream().noneMatch(old -> isDeclaration(old.address()) && !old.address().equals(key)),
                "Scope moves unsupported");
        if (isDeclaration(key)) {
            if (op.protectedWrite() && (key.type().equals(SCOPE) || key.type().equals(BINDING))) {
                if (key.type().equals(BINDING)) op.grantEdit();
                op.stageConfiguration(() -> applyDeclaration(change, key, image));
            } else applyDeclaration(change, key, image);
        } else {
            if (change.before().filter(ScopeAuthority::changesAuthority).isPresent()
                    || change.after().filter(ScopeAuthority::changesAuthority).isPresent())
                op.editing(ScopeOperation.Edit.AUTHORITY);
            new PolicyAliases(jdbc, limits).stage(op, change);
            if (op.protectedWrite()) op.stageConfiguration(() -> producerChanged(change));
            else producerChanged(change);
            authority.changed(key.type());
            change.before().map(Image::address).map(Address::type).filter(t -> !t.equals(key.type()))
                    .ifPresent(authority::changed);
        }
    }

    private void applyDeclaration(Change change, Address key, Image image) throws Exception {
        edit(() -> {
            require(change.before().stream().allMatch(old -> old.address().equals(key)), "Scope moves unsupported");
            if (key.type().equals(POLICY) || key.type().equals(POLICY_BINDING)) {
                policies().stage(change, key);
            } else if (key.type().equals(BINDING)) {
                applyBinding(change, image);
            } else if (change.after().isEmpty()) {
                delete(key);
            } else {
                var plan = (Compiled) ((POJONode) image.body()).getPojo();
                install(canonical(key), plan.definition(), plan.acrossNamespaces(), change.verb());
            }
            jdbc.update("""
                    insert into scope_admin_audit(event_id,operation_id,issued_at,actor,verb,api_version,kind,namespace,name)
                    values(?,?,?,?,?,?,?,?,?)
                    """, UUID.randomUUID(), coordinator.current().request().operationId(), System.currentTimeMillis(),
                    authority.actor(), change.verb(), key.type().apiVersion(), key.type().kind(), key.namespace(), key.name());
            return null;
        });
    }

    private boolean isDeclaration(Address address) {
        return administrative(address.type());
    }

    private void applyBinding(Change change, Image image) throws Exception {
        var key = image.address();
        authority.administer(key, change.verb());
        UUID removedSource = null;
        if (change.before().isPresent()) {
            if (change.after().isPresent() && change.before().get().body().equals(image.body())) return;
            // Deleting an endpoint already removed the private grant.
            for (UUID id : jdbc.queryForList("""
                    select grant_id from scope_grant where binding_namespace=? and binding_name=?
                    """, UUID.class, key.namespace(), key.name())) removedSource = remove(id);
        }
        // Evaluate the final grant set. An in-place edit need not break a still-valid path.
        if (change.after().isPresent()) {
            add(key, (ScopeGrant) ((POJONode) image.body()).getPojo());
        }
        if (removedSource != null) authority.refresh(graph.affected(Set.of(removedSource)));
    }

    /** The caller supplies the result of ScopeCompiler.compile with the trusted schema. */
    Stamp define(Address key, ScopeDefinition definition) throws Exception {
        return define(key, definition, false);
    }

    /** Creates or replaces a scope and returns its stamp. */
    Stamp define(Address key, ScopeDefinition definition, boolean acrossNamespaces) throws Exception {
        return edit(() -> install(canonical(key), definition, acrossNamespaces, null));
    }

    private Stamp install(Address key, ScopeDefinition definition, boolean acrossNamespaces, String verb) throws Exception {
        var existing = find(key);
        authority.administer(key, verb != null ? verb : existing.isEmpty() ? "create" : "update");
        var coverage = coverage(key, definition.operation());
        require(coverage.isEmpty() || key.namespace().isEmpty() && acrossNamespaces,
                "Direct selection outside scope ownership");
        if (existing.isPresent() && definition(existing.get().instance()).equals(definition)) return existing.get();
        String approvedBy = coverage.isEmpty() ? null : authority.approval(key);
        var inputs = inputs(definition.operation());
        require(inputs.size() <= limits.getInput(), "Scope input limit");
        var sources = resolve(inputs).stream().map(Stamp::instance).toList();
        require(new HashSet<>(sources).size() == sources.size(), "Duplicate scope input");

        var id = existing.map(Stamp::instance).orElseGet(UUID::randomUUID);
        var revision = UUID.randomUUID();
        if (existing.isEmpty()) {
            jdbc.update("""
                    insert into scope_instance(instance,api_version,kind,namespace,name,definition,revision)
                    values(?,?,?,?,?,?,?)
                    """, id, SCOPE.apiVersion(), SCOPE.kind(), key.namespace(), key.name(), revision, UUID.randomUUID());
        } else {
            // Hold every old downstream generation unavailable until independently rebuilt.
            invalidate(id);
            jdbc.update("update scope_instance set definition=? where instance=?", revision, id);
            jdbc.update("delete from scope_dependency where downstream=?", id);
            jdbc.update("delete from scope_definition where instance=?", id);
        }
        jdbc.update("""
                insert into scope_definition(instance,compiled,input_count,approved_by,approved_coverage)
                values (?,?,?,?,?)
                """, id, JSON.writeValueAsString(definition), inputs.size(), approvedBy,
                coverage.isEmpty() ? null : JSON.writeValueAsString(coverage));
        for (UUID source : sources) jdbc.update("insert into scope_dependency values (?,?)", source, id);
        new CandidateIndex(jdbc, limits, this).install(id, definition);
        authority.refresh(graph.validate(id));
        return stamp(key);
    }

    /** Returns the scopes that an operation reads. */
    static List<Address> inputs(Operation operation) {
        return switch (operation) {
            case Select ignored -> List.of();
            case Reference ref -> List.of(ref.targetScope());
            case Intersection intersection -> intersection.inputs();
            case Union union -> union.inputs();
            case Exclusion exclusion -> {
                var all = new ArrayList<>(exclusion.exclusions());
                all.add(exclusion.base());
                yield all;
            }
        };
    }

    private Set<String> coverage(Address key, Operation operation) {
        var rules = switch (operation) {
            case Select select -> select.rules();
            case Reference ref -> List.of(ref.source());
            default -> List.<Rule>of();
        };
        require(rules.size() <= limits.getInput(), "Scope rule limit");
        var result = new TreeSet<String>();
        long work = 0;
        for (var rule : rules) {
            require(rule.namespaces().size() <= limits.getInput() && rule.predicates().size() <= limits.getInput(),
                    "Scope rule complexity limit");
            for (var predicate : rule.predicates()) work += 1L + predicate.operands().size();
            require(work <= limits.getWork(), "Scope predicate work limit");
            for (String ns : rule.namespaces()) {
                if (!key.namespace().equals(ns)) result.add(ns);
            }
        }
        return result;
    }

    private void invalidate(UUID id) {
        for (UUID affected : graph.affected(Set.of(id))) {
            ScopeStore.invalidate(jdbc,affected);
        }
    }

    /** Deletes a scope and invalidates the scopes that depend on it. */
    void delete(Address key) throws Exception {
        edit(() -> {
            authority.administer(canonical(key), "delete");
            var id = stamp(key).instance();
            var order = graph.affected(Set.of(id));
            for (UUID affected : order) ScopeStore.invalidate(jdbc,affected);
            jdbc.update("delete from scope_instance where instance=?", id);
            // Cascaded edges stay absent even after recreation. Expected input counts survive.
            authority.refresh(order.subList(1, order.size()));
            return null;
        });
    }

    /** Grants the use of a scope, and returns the grant's ID. */
    UUID grant(ScopeGrant intent) throws Exception {
        coordinator.current().grantEdit();
        return edit(() -> {
            var key = new Address(BINDING, canonical(intent.source()).namespace(), UUID.randomUUID().toString());
            authority.administer(key, "create");
            return add(key, intent);
        });
    }

    private UUID add(Address binding, ScopeGrant intent) throws Exception {
        var id = UUID.randomUUID();
        var key = canonical(intent.source());
        require(binding.namespace().equals(key.namespace()), "Expected source ownership");
        authority.administer(key, "grant");
        var endpoints = resolve(intent.recipient() == null ? List.of(key) : List.of(key, intent.recipient()));
        var source = endpoints.getFirst();
        UUID recipient = intent.recipient() == null ? null : endpoints.getLast().instance();
        String namespace = intent.namespace();
        jdbc.update("""
                insert into scope_grant(grant_id,upstream,downstream,revision,recipient_namespace,follows,onward,
                                        binding_namespace,binding_name) values(?,?,?,?,?,?,?,?,?)
                """, id, source.instance(), recipient, source.definition(), namespace, intent.follows(), intent.onward(),
                binding.namespace(), binding.name());
        require(jdbc.queryForList("select grant_id from scope_grant where upstream=? limit ?",
                UUID.class, source.instance(), limits.getBucket() + 1L).size() <= limits.getBucket(), "Source grant limit");
        if (recipient != null) {
            require(jdbc.queryForList("select grant_id from scope_grant where downstream=? limit ?",
                    UUID.class, recipient, limits.getBucket() + 1L).size() <= limits.getBucket(), "Recipient grant limit");
        }
        authority.refresh(graph.affected(Set.of(source.instance())));
        return id;
    }

    /** Removes a grant and checks again the scopes that relied on it. */
    void revoke(UUID id) throws Exception {
        coordinator.current().grantEdit();
        edit(() -> {
            var binding = jdbc.queryForObject("select binding_namespace,binding_name from scope_grant where grant_id=?",
                    (rs, row) -> new Address(BINDING, rs.getString(1), rs.getString(2)), id);
            authority.administer(binding, "delete");
            authority.refresh(graph.affected(Set.of(remove(id))));
            return null;
        });
    }

    private UUID remove(UUID id) throws Exception {
        var source = jdbc.queryForObject("select upstream from scope_grant where grant_id=?", UUID.class, id);
        authority.administer(authority.address(source), "grant");
        jdbc.update("delete from scope_grant where grant_id=?", id);
        return source;
    }
}
