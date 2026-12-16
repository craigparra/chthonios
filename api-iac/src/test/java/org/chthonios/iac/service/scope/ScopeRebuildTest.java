package org.chthonios.iac.service.scope;

import java.util.*;
import java.util.concurrent.*;
import org.chthonios.iac.bus.ResourceOutputTransformerRoutes;
import org.chthonios.iac.model.core.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.test.util.ReflectionTestUtils;
import static org.chthonios.iac.service.scope.ScopeDefinition.*;
import static org.chthonios.iac.service.scope.ScopeWriterTest.API;
import static org.chthonios.iac.service.scope.ScopeWriterTest.KIND;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ScopeRebuildTest {
    static List<String> engines() { return ScopeDatabase.engines(); }
    private final ScopeWriterTest w = new ScopeWriterTest();
    private final ScopeGraphTest f = w.f;
    private ScopeRebuild rebuild;
    private GenerationActivation activation;

    private ScopeDatabase setup(String engine) throws Exception {
        var db = w.setup(engine);
        restart();
        return db;
    }

    private void restart() {
        rebuild = new ScopeRebuild(f.db.jdbc, f.coordinator, f.graph, f.catalog, f.authority, f.limits,
                (ScopeMaintenance) ReflectionTestUtils.getField(w.writer, "maintenance"), w.writer, w.repository,
                (IndexTrust) ReflectionTestUtils.getField(f.coordinator, "trust"));
        activation = new GenerationActivation(rebuild, f.db.jdbc, f.catalog, f.graph, f.limits);
    }

    @AfterEach void clear() { w.clear(); }
    private UUID activeGeneration() { return w.state().generation(); }
    private boolean ready() { return activeGeneration() != null; }
    private UUID definition() { return w.state().definition(); }
    private Set<String> activeMembers() { return w.committedMembers(); }
    private Set<String> independentFullEvaluation() {
        return Set.copyOf(f.db.jdbc.queryForList("""
                select id from resources where api_version=? and kind_val=? and namespace_val='one'
                """, String.class, API, KIND));
    }

    private void complete(UUID generation) throws Exception {
        for (int i=0; i<32; i++) {
            rebuild.catchUp(generation);
            if (activation.activate(generation)) return;
        }
        fail("Generation did not activate");
    }

    @ParameterizedTest @MethodSource("engines")
    void race(String engine) throws Exception {
        try (var db = setup(engine); var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            f.limits.setPage(1);
            var previousGeneration = activeGeneration();
            var instance = w.state().instance();
            var entered = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            var writer = executor.submit(() -> f.run(() -> {
                w.repository.storeResources(List.of(w.item("deleted"), w.item("moved"), w.item("stable")));
                entered.countDown();
                assertTrue(release.await(10, TimeUnit.SECONDS));
                return null;
            }));
            assertTrue(entered.await(10, TimeUnit.SECONDS));
            var start = executor.submit(() -> rebuild.start(instance));
            try {
                assertThrows(TimeoutException.class, () -> start.get(100, TimeUnit.MILLISECONDS));
            } finally { release.countDown(); }
            writer.get();
            UUID generation = start.get();
            var boundary = independentFullEvaluation();
            assertFalse(activation.activate(generation));
            f.run(() -> {
                w.repository.deleteResource(API, KIND, "one", "deleted");
                w.repository.moveResource(API, "one", KIND, "moved", "two", "elsewhere");
                w.repository.storeResource(w.item("new"));
                return null;
            });
            rebuild.catchUp(generation);
            restart();
            w.repository.storeResource(w.item("later"));
            for (int i = 0; i < 10 && !db.jdbc.queryForObject(
                    "select scanned from scope_checkpoint where generation=?", Boolean.class, generation); i++)
                rebuild.catchUp(generation);
            assertEquals(boundary, Set.copyOf(db.jdbc.queryForList(
                    "select resource_id from scope_member where generation=?", String.class, generation)));
            rebuild.catchUp(generation);
            restart();
            complete(generation);
            assertEquals(independentFullEvaluation(), activeMembers());
            assertNotEquals(previousGeneration, activeGeneration());
            assertFalse(activation.activate(generation));
            assertEquals(0, w.publications());
        }
    }

    private ResourceIndexPolicy policy(String expression) {
        var policy = new ResourceIndexPolicy();
        policy.setApiVersion(API);
        policy.setKind("ResourceIndexPolicy");
        policy.setMetadata(new GlobalMetadata(KIND));
        policy.setSpec(new ResourceIndexPolicySpec(List.of(
                new ResourceIndexPolicySpecItem("key", "i0", new ExpressionSpec("groovy", expression)))));
        return policy;
    }

    private boolean oldBasisUsable(Stamp old) { return old.equals(w.state()); }

    @ParameterizedTest @MethodSource("engines")
    void failedReindex(String engine) throws Exception {
        try (var db = setup(engine)) {
            var trust = (IndexTrust) ReflectionTestUtils.getField(f.coordinator, "trust");
            trust.setApprovedProducers(Set.of(new IndexTrust.Approval("groovy", "value", IndexTrust.VERSION),
                    new IndexTrust.Approval("groovy", "new", IndexTrust.VERSION)));
            ReflectionTestUtils.setField(f.catalog, "trust", trust);
            ReflectionTestUtils.setField(w.repository, "indexTrust", trust);
            f.catalog.checkProducers();
            var routes = mock(ResourceOutputTransformerRoutes.class);
            when(routes.transform(eq("groovy(value)"), any(Resource.class), anyString())).thenReturn(2L);
            when(routes.transform(eq("groovy(new)"), any(Resource.class), anyString()))
                    .thenThrow(new IllegalStateException("unavailable")).thenReturn(3L);
            ReflectionTestUtils.setField(w.repository, "resourceOutputTransformerRoutes", routes);
            w.repository.storeResource(policy("value"));
            w.repository.storeResource(w.item("existing"));
            var predicate = new ScopePredicate(ScopePredicate.Source.INDEX, "key", ScopePredicate.Scalar.NUMBER,
                    ScopePredicate.Operator.EQUALS, List.of(f.mapper.valueToTree(3)));
            var rule = new Rule(new TypeKey(API, KIND), List.of("one"), List.of(predicate));
            var scope = f.define(f.a, new ScopeDefinition(new Select(List.of(rule)), List.of()));
            complete(rebuild.start(scope.instance()));
            assertTrue(activeMembers().isEmpty());
            var old = w.state();
            var authoredDefinition = definition();
            var obsolete = rebuild.start(old.instance());
            w.repository.storeResource(policy("new"), false);
            assertFalse(activation.activate(obsolete));
            var generation = rebuild.start(old.instance());
            assertThrows(Exception.class, () -> rebuild.catchUp(generation));
            assertFalse(ready());
            assertEquals(authoredDefinition, definition());
            assertFalse(oldBasisUsable(old));
            assertEquals("Failed", rebuild.state(old.instance()));
            restart();
            generationAfterFailure(old);
            w.repository.deleteResource(API, "ResourceIndexPolicy", "", KIND);
            assertFalse(ready());
            assertThrows(Exception.class, () -> rebuild.start(old.instance()));
        }
    }

    private void generationAfterFailure(Stamp old) throws Exception {
        var next = rebuild.start(old.instance());
        w.repository.storeResource(w.item("during"));
        complete(next);
        assertEquals(independentFullEvaluation(), activeMembers());
        assertFalse(oldBasisUsable(old));
    }

    @ParameterizedTest @MethodSource("engines")
    void overflow(String engine) throws Exception {
        try (var db = setup(engine)) {
            var child = f.define(f.b, new ScopeDefinition(new Union(List.of(f.a)), List.of()));
            f.grant(new ScopeGrant(f.a, f.b));
            complete(rebuild.start(child.instance()));
            f.limits.setWork(1);
            w.repository.storeResource(w.item("retained"));
            assertTrue(writeCommitted());
            assertFalse(descendantReady());
            assertTrue(recoveryQueued(child.instance()));
            f.limits.setWork(4096);
            restart();
            for (int i=0; i<24 && !descendantReady(); i++) activation.recover();
            assertTrue(descendantReady());
            assertEquals(independentFullEvaluation(), activeMembers());
        }
    }

    private boolean writeCommitted() { return independentFullEvaluation().size() == 1; }
    private boolean descendantReady() { return f.catalog.stamp(f.b).generation() != null; }
    private boolean recoveryQueued(UUID id) { return rebuild.state(id).equals("Invalid"); }

    @ParameterizedTest @MethodSource("engines")
    void lostHistoryAndAbandonment(String engine) throws Exception {
        try (var db = setup(engine)) {
            var id = w.state().instance();
            var lost = rebuild.start(id);
            w.repository.storeResource(w.item("first"));
            assertEquals(1, db.jdbc.update("delete from scope_capture where generation=?", lost));
            rebuild.catchUp(lost);
            assertFalse(activation.activate(lost));
            var replaced = rebuild.start(id);
            var fresh = rebuild.start(id);
            assertThrows(IllegalArgumentException.class, () -> rebuild.catchUp(replaced));
            assertFalse(activation.activate(replaced));
            complete(fresh);
            assertEquals(independentFullEvaluation(), activeMembers());
            f.limits.setRetention(1);
            var lagging = rebuild.start(id);
            w.repository.storeResource(w.item("second"));
            w.repository.storeResource(w.item("third"));
            assertFalse(activation.activate(lagging));
            assertEquals(independentFullEvaluation(), activeMembers());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void abandonedPrivateGenerationCannotBeSeeded(String engine) throws Exception {
        try (var db = setup(engine)) {
            var maintenance = (ScopeMaintenance) ReflectionTestUtils.getField(w.writer, "maintenance");
            UUID id = w.state().instance();
            UUID abandoned = rebuild.start(id);
            rebuild.start(id);
            assertThrows(IllegalArgumentException.class, () -> f.run(() -> {
                maintenance.seed(id, Map.of(id, abandoned), List.of());
                return null;
            }));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void stalePinsAndProducer(String engine) throws Exception {
        try (var db = setup(engine)) {
            UUID id = w.state().instance();
            var stale = rebuild.start(id);
            rebuild.catchUp(stale);
            db.jdbc.update("update scope_fence set epoch=epoch+1 where fence_key='partition:all'");
            assertFalse(activation.activate(stale));
            var previous = rebuild.start(id);
            rebuild.catchUp(previous);
            var trust = (IndexTrust) ReflectionTestUtils.getField(f.coordinator, "trust");
            trust.setApprovedProducers(Set.of(new IndexTrust.Approval("groovy", "approved", IndexTrust.VERSION)));
            ReflectionTestUtils.setField(f.catalog, "trust", trust);
            f.catalog.checkProducers();
            assertFalse(activation.activate(previous));
            assertFalse(ready());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void revokeRestoreAndRebuildUpstream(String engine) throws Exception {
        try (var db = setup(engine)) {
            w.repository.storeResource(w.item("available"));
            var child = f.define(f.b, new ScopeDefinition(new Union(List.of(f.a)), List.of()));
            var grant = f.grant(new ScopeGrant(f.a, f.b));
            UUID abandoned = rebuild.start(child.instance());
            rebuild.catchUp(abandoned);
            f.run(() -> { f.catalog.revoke(grant); return null; });
            assertFalse(activation.activate(abandoned));
            assertFalse(descendantReady());
            f.grant(new ScopeGrant(f.a, f.b));
            for (int i=0; i<12 && !descendantReady(); i++) activation.recover();
            assertTrue(descendantReady());
            assertFalse(activation.activate(abandoned));
            UUID during = rebuild.start(child.instance());
            rebuild.catchUp(during);
            complete(rebuild.start(w.state().instance()));
            assertFalse(activation.activate(during));
            assertFalse(descendantReady());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void overlappingCaptures(String engine) throws Exception {
        try (var db = setup(engine)) {
            var other = new Address(ScopeCatalog.SCOPE, "one", "other");
            var sibling = f.define(other, f.catalog.definition(w.state().instance()));
            var a = rebuild.start(w.state().instance());
            var b = rebuild.start(sibling.instance());
            w.repository.storeResource(w.item("both"));
            complete(a);
            w.repository.storeResource(w.item("only-b"));
            restart();
            complete(b);
            assertEquals(independentFullEvaluation(), activeMembers());
            assertEquals(activeMembers(), Set.copyOf(db.jdbc.queryForList(
                    "select resource_id from scope_member where generation=?", String.class, b)));
            assertTrue(db.jdbc.queryForList("select 1 from scope_capture").isEmpty());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void scheduleAfterMandatoryInvalidation(String engine) throws Exception {
        try (var db = setup(engine)) {
            var order = new ArrayList<String>();
            var routes = new org.chthonios.iac.bus.ResourceIndexRoutes() {
                @Override public void reindex(String version, String kind) {
                    assertFalse(w.writer.active());
                    order.add("dispatch");
                }
            };
            var controller = new org.chthonios.iac.service.controller.ResourceIndexPolicyController(
                    API, "ResourceIndexPolicy", routes, w.cache, null);
            f.run(() -> {
                controller.updateResource(policy("new"));
                f.coordinator.current().invalidate(() -> order.add("cache"));
                assertTrue(order.isEmpty());
                return null;
            });
            assertEquals(List.of("cache", "dispatch"), order);
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void continuousUnrelatedTrafficAndBatchReplay(String engine) throws Exception {
        try (var db = setup(engine)) {
            // A due-time sweep of many healthy siblings must not starve
            // the bounded set of live captures.
            for (int i = 0; i < 6; i++) {
                var key = new Address(ScopeCatalog.SCOPE, "one", "healthy" + i);
                f.activate(f.define(key, f.select("one")));
            }
            var child = f.define(f.b, new ScopeDefinition(new Union(List.of(f.a)), List.of()));
            f.grant(new ScopeGrant(f.a, f.b));
            var generation = rebuild.start(child.instance());
            f.limits.setCapture(32);
            var unrelated = new ArrayList<Resource>();
            for (int i = 0; i < 40; i++) {
                var row = w.item("noise" + i);
                row.getMetadata().setNamespace("elsewhere");
                unrelated.add(row);
            }
            w.repository.storeResources(unrelated);
            assertEquals("Building", rebuild.state(child.instance()));
            assertEquals(0, db.jdbc.queryForObject(
                    "select watermark from scope_checkpoint where generation=?", Long.class, generation));
            f.limits.setCapture(4096);
            rebuild.catchUp(generation);
            w.repository.moveResource(API, "elsewhere", KIND, "noise0", "one", "moved-in");
            for (int i = 0; i < 5; i++) w.repository.storeResource(w.item("entered" + i));
            w.repository.moveResource(API, "one", KIND, "entered0", "elsewhere", "moved-out");
            assertEquals(7, db.jdbc.queryForObject(
                    "select watermark from scope_checkpoint where generation=?", Long.class, generation));
            for (int i = 0; i < 4 && !descendantReady(); i++) {
                for (int j = 0; j < 3; j++) {
                    var row = w.item("more" + i + "-" + j);
                    row.getMetadata().setNamespace("elsewhere");
                    w.repository.storeResource(row);
                }
                activation.recover();
            }
            assertEquals(generation, f.catalog.stamp(f.b).generation());
            assertEquals(independentFullEvaluation(), Set.copyOf(db.jdbc.queryForList(
                    "select resource_id from scope_member where generation=?", String.class, generation)));
            assertTrue(ready());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void oversizedSnapshotPageShrinks(String engine) throws Exception {
        try (var db = setup(engine)) {
            var predicates = new ArrayList<ScopePredicate>();
            var labels = new HashMap<String, String>();
            for (int i = 0; i < 16; i++) {
                String key = "key" + i;
                predicates.add(new ScopePredicate(ScopePredicate.Source.LABEL, key, ScopePredicate.Scalar.STRING,
                        ScopePredicate.Operator.EQUALS, List.of(f.mapper.valueToTree("yes"))));
                labels.put(key, "yes");
            }
            var rows = new ArrayList<Resource>();
            for (int i = 0; i < 128; i++) {
                var row = w.item("labelled" + i);
                row.getMetadata().setLabels(labels);
                rows.add(row);
            }
            w.repository.storeResources(rows);
            var rule = new Rule(new TypeKey(API, KIND), List.of("one"), predicates);
            var scope = f.define(f.a, new ScopeDefinition(new Select(List.of(rule)), List.of()));
            var generation = rebuild.start(scope.instance());
            rebuild.catchUp(generation);
            restart();
            complete(generation);
            assertEquals(128, activeMembers().size());
            assertEquals(independentFullEvaluation(), activeMembers());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void deletingLastScopeDefersAndDrainsPrivateRows(String engine) throws Exception {
        try (var db = setup(engine)) {
            f.limits.setPage(1);
            var old = w.state();
            var abandoned = rebuild.start(old.instance());
            for (int i = 0; i < 3; i++) w.repository.storeResource(w.item("orphan" + i));
            f.run(() -> { f.catalog.delete(f.a); return null; });
            assertThrows(IllegalArgumentException.class, () -> f.catalog.stamp(f.a));
            assertFalse(activation.activate(abandoned));
            assertEquals(3, db.jdbc.queryForObject("select count(*) from scope_member", Integer.class));
            assertEquals(3, db.jdbc.queryForObject("select count(*) from scope_capture", Integer.class));
            activation.recover();
            assertTrue(db.jdbc.queryForObject("select count(*) from scope_member", Integer.class) >= 2);
            restart();
            for (int i = 0; i < 20; i++) activation.recover();
            assertEquals(0, db.jdbc.queryForObject("select count(*) from scope_generation", Integer.class));
            assertEquals(0, db.jdbc.queryForObject("select count(*) from scope_retired", Integer.class));
            var replacement = f.define(f.a, f.select("one"));
            assertNotEquals(old.instance(), replacement.instance());
            assertNull(replacement.generation());
        }
    }
}
