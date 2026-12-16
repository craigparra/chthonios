package org.chthonios.iac.service.scope;

import java.security.MessageDigest;
import java.util.*;
import org.chthonios.core.auth.GroupLookup;
import org.chthonios.core.lang.ServiceUnavailableException;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.encryption.service.EncryptionService;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.ResourceMetadata;
import org.chthonios.iac.model.rbac.Role;
import org.chthonios.iac.model.rbac.RoleBinding;
import org.chthonios.iac.service.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.dataformat.yaml.YAMLMapper;
import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.iac.service.scope.ScopeGraphTest.*;
import static org.chthonios.iac.service.scope.ScopePage.Coverage.*;
import static org.junit.jupiter.api.Assertions.*;

class ScopePageTest {
    static List<String> engines() { return ScopeDatabase.engines(); }
    final ScopeBasisTest basis = new ScopeBasisTest();
    final ScopeGraphTest f = basis.f;
    final GenericApplicationContext context = new GenericApplicationContext();
    final Address a = f.a;
    ScopePages pages;
    BasisService service;
    Basis original;
    Set<String> membership = Set.of();
    int lookups;

    @AfterEach void clear() { context.close(); f.clear(); }

    void setup() throws Exception {
        ReflectionTestUtils.setField(f.repository, "queryLimit", 128);
        var registry = (ResourceRegistry) ReflectionTestUtils.getField(f.repository, "resourceRegistry");
        var cache = new ResourceLocalCache(f.repository);
        var groups = new GroupLookup(null, null) {
            @Override public Set<String> freshGroups(AuthenticationDetails caller) throws ServiceUnavailableException {
                lookups++;
                if (membership == null) throw new ServiceUnavailableException();
                return membership;
            }
        };
        var auth = new ResourceAuthenticator(registry, cache, null, f.mapper, groups);
        var factory = new ResourceControllerFactory(new EncryptionService(), f.mapper, null, null, f.repository, null, null, null,
                registry, cache, auth, null, null, null, null, null, context.getEnvironment());
        context.getBeanFactory().registerSingleton("cache", cache);
        context.getBeanFactory().registerSingleton("factory", factory);
        context.getBeanFactory().registerSingleton(SCOPE.apiVersion() + "/cryptograph/controller", factory.cryptographController());
        context.refresh();
        registry.setApplicationContext(context);
        factory.setApplicationContext(context);
        crd("[]");
        service = basis.service();
        original = basis.acquire();
        pages = new ScopePages(f.db.jdbc, f.coordinator, service, f.authority, auth, registry, f.repository, f.mapper, f.limits);
        f.limits.setPage(2);
    }

    void crd(String advice) {
        f.db.jdbc.update("delete from resources where kind='customresourcedefinition'");
        f.insert(SCOPE.apiVersion(), "CustomResourceDefinition", "", "claim", new YAMLMapper().readValue("""
                apiVersion: test.org/v1
                kind: Claim
                advice: %s
                """.formatted(advice), Object.class), null);
    }

    void member(String name) {
        f.insert(CLAIM.apiVersion(), CLAIM.kind(), "one", name, Map.of("score", 3), Map.of(Resource.Annotations.REVISION, 7));
        f.db.jdbc.update("update resources set id=? where kind='claim' and name=?", "private-" + name, name);
        f.db.jdbc.update("insert into scope_member values (?,?)", f.catalog.stamp(a).generation(), "private-" + name);
    }

    void grant(String scopeVerbs, String get, String list) {
        grant(scopeVerbs, get, list, false);
    }

    void grant(String scopeVerbs, String get, String list, boolean create) {
        f.protect("default");
        var yaml = new YAMLMapper();
        f.insert(RBAC, "Role", "", "consumer", yaml.readValue("""
                metadata: {name: consumer}
                spec:
                  rules:
                    - {apiGroups: [iac.chthonios.org], resources: [ResourceScope], verbs: [%s]}
                    - {apiGroups: [test.org], resources: [Claim], resourceNames: [%s], verbs: [get]}
                    - {apiGroups: [test.org], resources: [Claim], resourceNames: [%s], verbs: [list%s]}
                """.formatted(scopeVerbs, get, list, create ? ",create,store,update" : ""), Role.class).getSpec(), null);
        f.insert(RBAC, "RoleBinding", "", "consumer", yaml.readValue("""
                metadata: {name: consumer}
                spec:
                  subjects: [{kind: User, name: reviewer, apiGroup: rbac.chthonios.org}]
                  roleRef: {kind: Role, name: consumer, apiGroup: rbac.chthonios.org}
                """, RoleBinding.class).getSpec(), null);
        f.authority.changed(new TypeKey(RBAC, "RoleBinding"));
    }

    ScopePage read(Optional<String> cursor) throws Exception {
        return pages.read(original.token(), a, cursor, 1);
    }

    @ParameterizedTest @MethodSource("engines")
    void permissionChange(String engine) throws Exception {
        try (var db = f.setup(engine)) {
            setup();
            member("earlier"); member("first"); member("second");
            f.run(() -> { grant("observe,enumerate", "first,second", "'*'"); return null; });
            var previous = f.catalog.stamp(a).revision();
            var first = read(Optional.empty());
            assertEquals("first", first.members().getFirst().address().name());
            assertTrue(first.cursor().isPresent());
            f.run(() -> { grant("observe,enumerate", "'*'", "'*'"); return null; });
            assertThrows(RestartTraversal.class, () -> read(first.cursor()));
            assertEquals(previous, f.catalog.stamp(a).revision());
            assertEquals("earlier", read(Optional.empty()).members().getFirst().address().name());
            f.run(() -> { grant("observe", "'*'", "'*'"); return null; });
            assertThrows(RestartTraversal.class, () -> read(Optional.empty()));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void coverage(String engine) throws Exception {
        try (var db = f.setup(engine)) {
            setup();
            f.run(() -> { grant("observe,enumerate", "one,three", "two,three"); return null; });
            var hiddenEmptyShape = read(Optional.empty());
            member("one"); member("two");
            var hiddenPopulatedShape = read(Optional.empty());
            assertEquals(hiddenEmptyShape, hiddenPopulatedShape);
            member("three"); member("ztail");
            var undisclosed = read(Optional.empty());
            assertEquals(UNKNOWN, undisclosed.coverage());
            assertTrue(undisclosed.cursor().isEmpty());
            assertEquals("three", undisclosed.members().getFirst().address().name());
            assertFalse(f.mapper.writeValueAsString(undisclosed).contains("private-"));
            f.run(() -> { grant("observe,enumerate,coverage", "one,three,ztail", "two,three,ztail"); return null; });
            var first = read(Optional.empty());
            assertEquals(UNKNOWN, first.coverage());
            assertTrue(first.cursor().isPresent());
            var disclosed = read(first.cursor());
            assertEquals(INCOMPLETE, disclosed.coverage());
            assertTrue(disclosed.cursor().isEmpty());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void scoreOnly(String engine) throws Exception {
        try (var db = f.setup(engine)) {
            setup();
            var maintenance = new ScopeMaintenance(db.jdbc, f.limits, f.catalog, f.graph,
                    new CandidateIndex(db.jdbc, f.limits, f.catalog));
            var writer = new RepositoryParticipation(f.coordinator, f.catalog, maintenance, f.authority, db.jdbc,
                    context.getBean(ResourceLocalCache.class), new ConditionalCommit(f.catalog, service));
            context.getBeanFactory().registerSingleton("writer", writer);
            ReflectionTestUtils.setField(f.repository, "participation", context.getBeanProvider(RepositoryParticipation.class));
            var narrow = new ScopeDefinition.Sensitivity(CLAIM, List.of(List.of("spec", "text")), List.of());
            f.activate(f.define(a, new ScopeDefinition(f.select("one").operation(), List.of(narrow))));
            for (var name : List.of("first", "second")) {
                var item = new Resource(CLAIM.apiVersion(), CLAIM.kind(), new ResourceMetadata(name, "one"), Map.of("score", 3));
                Resource.Annotations.add(item, Resource.Annotations.REVISION, 7);
                f.repository.storeResource(item);
            }
            original = service.acquire(Set.of(a));
            var first = read(Optional.empty());
            assertEquals(UNKNOWN, first.coverage());
            var old = read(first.cursor()).members().getFirst();
            f.repository.storeResource(new Resource(CLAIM.apiVersion(), CLAIM.kind(), new ResourceMetadata("other", "billing"), Map.of()));
            var item = f.repository.queryResource(CLAIM.apiVersion(), CLAIM.kind(), "one", old.address().name());
            item.setSpec(Map.of("score", 9));
            f.repository.storeResource(item, false);
            var second = read(first.cursor());
            assertEquals(COMPLETE, second.coverage());
            var observed = second.members().getFirst();
            assertEquals(9, observed.body().path("spec").path("score").intValue());
            assertEquals("7", observed.revision());
            assertNotEquals(old.digest(), observed.digest());
            assertEquals(original.entries(), f.run(() -> service.observe(original.token())));
            item.setSpec(Map.of("text", "tracked"));
            f.repository.storeResource(item, false);
            assertThrows(RestartTraversal.class, () -> read(first.cursor()));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void cursorBindingAndFullVector(String engine) throws Exception {
        try (var db = f.setup(engine)) {
            setup();
            member("first"); member("second");
            var next = read(Optional.empty()).cursor();
            assertTrue(next.isPresent());
            assertThrows(RestartTraversal.class, () -> read(Optional.of("altered")));
            assertThrows(RestartTraversal.class, () -> pages.read(original.token(), f.b, next, 1));
            assertThrows(RestartTraversal.class, () -> pages.read(original.token(), a, next, 2));
            var other = service.acquire(Set.of(a, f.b));
            assertThrows(RestartTraversal.class, () -> pages.read(other.token(), a, next, 1));
            f.signIn("other");
            assertThrows(RestartTraversal.class, () -> read(next));
            f.signIn("reviewer");
            ThreadLocalState.headers.get().put(IAM_PASSPHRASE, "different");
            assertThrows(RestartTraversal.class, () -> read(next));
            ThreadLocalState.headers.get().remove(IAM_PASSPHRASE);
            db.jdbc.update("update scope_instance set revision=? where name='b'", UUID.randomUUID());
            assertThrows(RestartTraversal.class, () -> read(next));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void nativeMasking(String engine) throws Exception {
        try (var db = f.setup(engine)) {
            setup();
            f.insert(SCOPE.apiVersion(), "Cryptograph", "one", "secret",
                    Map.of("key", "raw-key", "passphrase", "raw-password", "salt", "raw-salt"),
                    Map.of(Resource.Annotations.REVISION, 8));
            db.jdbc.update("insert into scope_member select ?, id from resources where kind='cryptograph'",
                    f.catalog.stamp(a).generation());
            var body = read(Optional.empty()).members().getFirst().body();
            assertFalse(body.toString().contains("raw-"));
            assertEquals(0, body.path("spec").path("iterations").intValue());
            assertEquals(f.mapper.valueToTree(context.getBean(ResourceControllerFactory.class).cryptographController()
                    .getResource("one", "secret")), body);
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void tamperAndExpiry(String engine) throws Exception {
        try (var db = f.setup(engine)) {
            setup();
            member("first"); member("second");
            var next = read(Optional.empty()).cursor();
            var saved = db.jdbc.queryForMap("select * from scope_cursor").toString();
            assertFalse(saved.contains(next.orElseThrow()));
            assertFalse(saved.contains(original.token()));
            assertFalse(saved.contains("reviewer"));
            db.jdbc.update("update scope_cursor set omitted=true");
            assertThrows(RestartTraversal.class, () -> read(next));
            var expired = new AuthenticationDetails("default", "reviewer", List.of(), List.of("iac:write"), null, List.of(), 1);
            ThreadLocalState.headers.get().put(IAM_AUTH_DETAILS, f.mapper.writeValueAsString(expired));
            assertThrows(RestartTraversal.class, () -> read(Optional.empty()));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void mixedAdvice(String engine) throws Exception {
        try (var db = f.setup(engine)) {
            setup();
            member("one");
            var visible = read(Optional.empty()).members().getFirst();
            var get = visible.body();
            var list = visible.body();
            ((tools.jackson.databind.node.ObjectNode) get.get("spec")).put("getOnly", "private");
            ((tools.jackson.databind.node.ObjectNode) list.get("spec")).put("listOnly", "private");
            var blank = visible.body();
            ((tools.jackson.databind.node.ObjectNode) blank.at("/metadata/annotations")).put(Resource.Annotations.REVISION, " ");
            assertThrows(RestartTraversal.class, () -> MemberView.combine(f.mapper, blank, blank));
            var combined = MemberView.combine(f.mapper, get, list);
            assertEquals(visible, combined);
            assertEquals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(f.mapper.writeValueAsBytes(visible.body()))), combined.digest());
            ((tools.jackson.databind.node.ObjectNode) list.get("spec")).put("score", "masked");
            assertThrows(RestartTraversal.class, () -> MemberView.combine(f.mapper, get, list));
            crd("[{advice: before, verbs: [create], actions: []}]");
            assertEquals(COMPLETE, read(Optional.empty()).coverage());
            crd("[{advice: after, verbs: [list], actions: []}]");
            assertThrows(RestartTraversal.class, () -> read(Optional.empty()));
            crd("[{advice: before, verbs: [GET], actions: []}]");
            assertThrows(RestartTraversal.class, () -> read(Optional.empty()));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void groups(String engine) throws Exception {
        try (var db = f.setup(engine)) {
            setup();
            member("first"); member("second");
            f.run(() -> { grant("observe,enumerate", "'*'", "'*'"); return null; });
            var binding = new YAMLMapper().readValue("""
                metadata: {name: consumer}
                spec:
                  subjects: [{kind: Group, name: peers, apiGroup: rbac.chthonios.org}]
                  roleRef: {kind: Role, name: consumer, apiGroup: rbac.chthonios.org}
                """, RoleBinding.class);
            db.jdbc.update("update resources set spec=? where kind='rolebinding' and name='consumer'",
                    f.mapper.writeValueAsBytes(binding.getSpec()));
            membership = Set.of("peers");
            var next = read(Optional.empty()).cursor();
            assertEquals(1, lookups);
            membership = Set.of("peers", "billing");
            assertThrows(RestartTraversal.class, () -> read(next));
            membership = Set.of();
            assertThrows(RestartTraversal.class, () -> read(next));
            membership = null;
            assertThrows(RestartTraversal.class, () -> read(next));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void restrictedDependency(String engine) throws Exception {
        try (var db = f.setup(engine)) {
            setup();
            f.define(f.c, f.ref(f.c, a));
            f.grant(new ScopeGrant(a, f.c));
            f.activate(f.catalog.stamp(f.c));
            var both = service.acquire(Set.of(f.b, f.c));
            f.protect("one", "coverage");
            assertEquals(UNKNOWN, pages.read(both.token(), f.c, Optional.empty(), 1).coverage());
            f.protect("one");
            var independent = service.acquire(Set.of(f.b));
            assertEquals(COMPLETE, pages.read(independent.token(), f.b, Optional.empty(), 1).coverage());
            assertThrows(RestartTraversal.class, () -> pages.read(both.token(), f.b, Optional.empty(), 1));
            f.signIn("admin");
            db.jdbc.update("update scope_instance set active_generation=null where name='a'");
            assertThrows(RestartTraversal.class, () -> pages.read(both.token(), f.c, Optional.empty(), 1));
        }
    }
}
