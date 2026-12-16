package org.chthonios.iac.service.scope;

import java.util.*;
import java.util.concurrent.*;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.iac.conf.ScopeConfiguration;
import org.chthonios.iac.model.core.*;
import org.chthonios.iac.model.rbac.Role;
import org.chthonios.iac.model.rbac.RoleBinding;
import org.chthonios.iac.service.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;
import static org.chthonios.core.bus.Headers.IAM_AUTH_DETAILS;
import static org.chthonios.iac.service.scope.ScopeDefinition.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ScopeGraphTest {
    static List<String> engines() { return ScopeDatabase.engines(); }
    static final TypeKey SCOPE = new TypeKey("iac.chthonios.org/v1", "ResourceScope");
    static final TypeKey CLAIM = new TypeKey("test.org/v1", "Claim");
    final Address a = new Address(SCOPE, "one", "a");
    final Address b = new Address(SCOPE, "two", "b");
    final Address c = new Address(SCOPE, "three", "c");
    final Address local = new Address(SCOPE, "two", "local");
    final ScopeLimits limits = new ScopeLimits();
    final Map<String, List<Resource>> resources = new HashMap<>();
    final ObjectMapper mapper = new ObjectMapper();
    ScopeDatabase db;
    ScopeCoordinator coordinator;
    ScopeGraph graph;
    ScopeCatalog catalog;
    ScopeAuthority authority;
    ResourceAuthenticator authenticator;

    ScopeDatabase setup(String engine) throws Exception {
        db = new ScopeDatabase(engine, false);
        var repo = mock(ResourceRepository.class);
        when(repo.queryKindredResources(anyString(),anyString(),any(),eq(0),anyInt())).thenAnswer(call -> {
            String kind = call.getArgument(1);
            String api = kind.startsWith("Role") ? "rbac.chthonios.org/v1" : SCOPE.apiVersion();
            assertEquals(api, (String) call.getArgument(0));
            var items = resources.getOrDefault(kind, List.of());
            return new ResourceList(new ResultListMetadata(items.size(), 0, items.size()), new ResourceListSpec(items));
        });
        var registry = mock(ResourceRegistry.class);
        when(registry.getCanonicalKind(anyString())).thenAnswer(call -> call.getArgument(0));
        authenticator = new ResourceAuthenticator(registry, new ResourceLocalCache(repo), null, mapper, null);
        var store = new ScopeStore(db.jdbc);
        coordinator = new ScopeCoordinator(new ScopeConfiguration().scopeTransaction(db.jdbc.getDataSource()), store, 4);
        graph = new ScopeGraph(db.jdbc, limits);
        var fences = new ScopeFences(db.jdbc);
        authority = new ScopeAuthority(db.jdbc, graph, authenticator, fences, limits);
        catalog = new ScopeCatalog(db.jdbc, graph, authority, coordinator, fences, limits);
        return db;
    }

    @AfterEach void clear() { ThreadLocalState.clear(); }

    <T> T run(Callable<T> action) throws Exception {
        return coordinator.run(new Request(UUID.randomUUID().toString(), "update", a, Optional.empty(), false), action);
    }

    ScopeDefinition select(String ns) {
        return new ScopeDefinition(new Select(List.of(new Rule(CLAIM, List.of(ns), List.of()))), List.of());
    }

    ScopeDefinition ref(Address owner, Address input) {
        var rule = new Rule(CLAIM, List.of(owner.namespace()), List.of());
        return new ScopeDefinition(new Reference(rule, "ref", input, CLAIM, input.namespace(), new QualifiedName()), List.of());
    }

    Stamp define(Address owner, ScopeDefinition definition) throws Exception {
        return run(() -> catalog.define(owner, definition));
    }

    UUID grant(ScopeGrant grant) throws Exception { return run(() -> catalog.grant(grant)); }
    boolean usable(Address target) { return catalog.eligible(catalog.stamp(target).instance()); }
    void activate(Stamp stamp) {
        UUID id = UUID.randomUUID();
        db.jdbc.update("insert into scope_generation values (?,?,?)", id, stamp.instance(), stamp.definition());
        db.jdbc.update("update scope_instance set active_generation=? where instance=?", id, stamp.instance());
    }

    @ParameterizedTest @MethodSource("engines")
    void delegation(String engine) throws Exception {
        try (var ignored = setup(engine)) {
            var source = define(a, select("one"));
            var pinned = define(b, ref(b, a));
            var following = define(c, ref(c, a));
            assertFalse(usable(b));
            var defaultGrant = new ScopeGrant(a, b);
            assertFalse(defaultGrant.onward());
            grant(defaultGrant);
            grant(new ScopeGrant(a, c, true, false));
            assertTrue(usable(b));
            activate(pinned);
            activate(following);
            var edit = new ScopeDefinition(select("one").operation(), List.of(new Sensitivity(CLAIM, List.of(), List.of("ref"))));
            assertNotEquals(source.definition(), define(a, edit).definition());
            assertFalse(usable(b));
            assertTrue(usable(c));
            assertNull(catalog.stamp(b).generation());
            assertNull(catalog.stamp(c).generation());
            assertEquals(edit, catalog.definition(source.instance()));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void identity(String engine) throws Exception {
        try (var ignored = setup(engine)) {
            var source = define(a, select("one"));
            var original = define(b, ref(b, a));
            grant(new ScopeGrant(a, b));
            run(() -> { catalog.delete(b); return null; });
            assertNotEquals(original.instance(), define(b, ref(b, a)).instance());
            assertFalse(usable(b));
            define(local, ref(local, b));
            var child = define(c, ref(c, local));
            grant(new ScopeGrant(a, b));
            grant(new ScopeGrant(local, c));
            assertFalse(usable(c));
            var first = grant(new ScopeGrant(a, b, false, true));
            var second = grant(ScopeGrant.namespace(a, "two", false, true));
            assertTrue(usable(c));
            activate(child);
            run(() -> { catalog.revoke(first); return null; });
            assertTrue(usable(c));
            assertNotNull(catalog.stamp(c).generation());
            run(() -> { catalog.revoke(second); return null; });
            assertFalse(usable(c));
            assertNull(catalog.stamp(c).generation());
            assertTrue(usable(local));
            run(() -> { catalog.delete(a); return null; });
            assertNotEquals(source.instance(), define(a, select("one")).instance());
            grant(new ScopeGrant(a, b));
            define(b, ref(b, a));
            assertFalse(usable(b));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void concurrentCycle(String engine) throws Exception {
        try (var ignored = setup(engine); var executor = Executors.newFixedThreadPool(2)) {
            var left = define(a, select("one"));
            var right = define(b, select("two"));
            var barrier = new CyclicBarrier(2);
            class Edit implements Callable<Integer> {
                final Address owner, input;
                Edit(Address owner, Address input) { this.owner = owner; this.input = input; }
                public Integer call() throws Exception {
                    barrier.await(10, TimeUnit.SECONDS);
                    try { define(owner, ref(owner, input)); return 1; }
                    catch (IllegalArgumentException rejected) {
                        assertTrue(rejected.getMessage().contains("cycle"));
                        return 0;
                    }
                }
            }
            var x = executor.submit(new Edit(a,b));
            var y = executor.submit(new Edit(b,a));
            assertEquals(1, x.get(20, TimeUnit.SECONDS) + y.get(20, TimeUnit.SECONDS));
            assertEquals(2, graph.affected(Set.of(left.instance(),right.instance())).size());
            assertFalse(graph.inputs(left.instance()).contains(right.instance())
                    && graph.inputs(right.instance()).contains(left.instance()));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void replacePendingAndBoundGraph(String engine) throws Exception {
        try (var ignored = setup(engine)) {
            var left = define(a, select("one"));
            var right = define(b, select("two"));
            var child = define(c, ref(c, a));
            assertFalse(usable(c));
            var union = new ScopeDefinition(new Union(List.of(c, b)), List.of());
            assertThrows(IllegalArgumentException.class, () -> define(a, union));
            var replacement = new ScopeDefinition(new Exclusion(b, List.of(a)), List.of());
            var changed = define(c, replacement);
            assertEquals(child.instance(), changed.instance());
            assertEquals(replacement, catalog.definition(changed.instance()));
            assertEquals(changed, define(c, replacement));
            assertEquals(List.of(right.instance(),child.instance()), graph.affected(Set.of(right.instance())));
            var intersection = new ScopeDefinition(new Intersection(List.of(a, c)), List.of());
            assertThrows(IllegalArgumentException.class, () -> define(b, intersection));
            define(c, ref(c, b));
            assertEquals(List.of(left.instance()), graph.affected(Set.of(left.instance())));
            limits.setFanOut(1);
            assertThrows(IllegalArgumentException.class, () -> define(a, ref(a, b)));
            limits.setDepth(2);
            assertThrows(IllegalArgumentException.class, () -> define(b, ref(b, a)));
            limits.setDepth(3);
            limits.setClosure(2);
            assertThrows(IllegalArgumentException.class, () -> define(b, ref(b, a)));
            assertTrue(graph.inputs(right.instance()).isEmpty());
        }
    }

    void signIn(String user) {
        var details = new AuthenticationDetails("default", user, List.of(), List.of("iac:write"), null, List.of(), Long.MAX_VALUE);
        ThreadLocalState.headers.get().put(IAM_AUTH_DETAILS, mapper.writeValueAsString(details));
    }

    void protect(String namespace) {
        var yaml = new YAMLMapper();
        resources.put("Role", List.of(yaml.readValue("""
                metadata: {name: root, namespace: %s}
                spec:
                  rules: [{apiGroups: ['*'], resources: ['*'], verbs: ['*']}]
                """.formatted(namespace), Role.class)));
        resources.put("RoleBinding", List.of(yaml.readValue("""
                metadata: {name: root, namespace: %s}
                spec:
                  subjects: [{kind: User, name: admin, apiGroup: rbac.chthonios.org}]
                  roleRef: {kind: Role, name: root, apiGroup: rbac.chthonios.org}
                """.formatted(namespace), RoleBinding.class)));
    }

    @ParameterizedTest @MethodSource("engines")
    void hiddenDependenciesAndAccessEpoch(String engine) throws Exception {
        try (var ignored = setup(engine)) {
            signIn("reader");
            define(a, select("one"));
            define(b, ref(b,a));
            grant(new ScopeGrant(a,b));
            run(() -> { authority.require(b, "condition"); return null; });
            var epoch = authority.epoch();
            var key = new Address(new TypeKey("rbac.chthonios.org/v1","RoleBinding"), "parent", "root");
            var image = new Image("binding", key, mapper.createObjectNode(), Map.of());
            var change = new Change("create", Optional.empty(), Optional.of(image));
            assertThrows(IllegalStateException.class, () -> run(() -> {
                catalog.apply(change);
                throw new IllegalStateException("rollback");
            }));
            assertEquals(epoch, authority.epoch());
            run(() -> { catalog.apply(change); return null; });
            assertNotEquals(epoch, authority.epoch());
            resources.put("Namespace", List.of(new YAMLMapper().readValue("""
                    metadata:
                      name: one
                      annotations: {iac.chthonios.org/parent-resource: iac.chthonios.org/v1/default/Namespace/parent}
                    """, Namespace.class)));
            protect("parent");
            assertThrows(UnauthorisedAccessException.class, () -> run(() -> { authority.require(b,"condition"); return null; }));
            assertThrows(UnauthorisedAccessException.class, () -> grant(new ScopeGrant(a,b)));
            protect("default");
            assertThrows(UnauthorisedAccessException.class, () -> define(b, select("two")));
            signIn("admin");
            run(() -> { authority.require(b,"condition"); return null; });
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void explicitGlobalApproval(String engine) throws Exception {
        try (var ignored = setup(engine)) {
            var global = new Address(SCOPE, "default", "all");
            assertThrows(IllegalArgumentException.class, () -> define(a, select("two")));
            assertThrows(IllegalArgumentException.class, () -> define(global, select("two")));
            signIn("admin");
            var approved = run(() -> catalog.define(global, select("two"), true));
            assertEquals("admin", db.jdbc.queryForObject("select approved_by from scope_definition where instance=?",
                    String.class, approved.instance()));
            assertEquals(select("two"), catalog.definition(approved.instance()));
        }
    }

    void apply(Image before, Image after) throws Exception {
        String verb = before == null ? "create" : after == null ? "delete" : "update";
        run(() -> { catalog.apply(new Change(verb, Optional.ofNullable(before), Optional.ofNullable(after))); return null; });
    }

    @ParameterizedTest @MethodSource("engines")
    void configurationChanges(String engine) throws Exception {
        try (var ignored = setup(engine)) {
            var binding = new Address(new TypeKey(SCOPE.apiVersion(), "ResourceScopeBinding"), "one", "read");
            var source = ScopeCatalog.compiled(a, select("one"), false);
            var recipient = ScopeCatalog.compiled(b, ref(b, a), false);
            var pinned = ScopeCatalog.binding(binding, new ScopeGrant(a, b));
            apply(null, source);
            apply(null, recipient);
            apply(null, pinned);
            assertTrue(usable(b));
            var original = catalog.stamp(a);
            apply(source, source);
            assertEquals(original, catalog.stamp(a));
            var edited = ScopeCatalog.compiled(a, new ScopeDefinition(select("one").operation(),
                    List.of(new Sensitivity(CLAIM, List.of(), List.of("x")))), false);
            apply(source, edited);
            apply(pinned, pinned);
            assertFalse(usable(b));
            var following = ScopeCatalog.binding(binding, new ScopeGrant(a, b, true, false));
            apply(pinned, following);
            assertTrue(usable(b));
            assertThrows(IllegalArgumentException.class, () -> apply(edited, recipient));
            activate(catalog.stamp(b));
            var active = catalog.stamp(b);
            var onward = ScopeCatalog.binding(binding, new ScopeGrant(a,b,true,true));
            apply(following, onward);
            assertEquals(active, catalog.stamp(b));
            apply(onward, null);
            assertFalse(usable(b));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void durablePredicatesAndCanonicalIdentity(String engine) throws Exception {
        try (var ignored = setup(engine)) {
            var predicate = new ScopePredicate(ScopePredicate.Source.INDEX, "score", ScopePredicate.Scalar.NUMBER,
                    ScopePredicate.Operator.EQUALS, List.of(mapper.getNodeFactory().numberNode(
                    new java.math.BigDecimal("1.1234567890123456789"))));
            var rule = new Rule(CLAIM, List.of("one"), List.of(predicate));
            var definition = new ScopeDefinition(new Select(List.of(rule)), List.of());
            var stamp = define(a, definition);
            assertEquals(definition, catalog.definition(stamp.instance()));
            var alias = new Address(new TypeKey(SCOPE.apiVersion(), "resourcescope"), "ONE", "A");
            assertEquals(stamp, define(alias, definition));
            var dependency = ref(b, a);
            assertEquals(dependency, catalog.definition(define(b, dependency).instance()));
            var ambiguous = new ScopeDefinition(new Union(List.of(alias, a)), List.of());
            assertThrows(IllegalArgumentException.class, () -> define(c, ambiguous));
        }
    }
}
