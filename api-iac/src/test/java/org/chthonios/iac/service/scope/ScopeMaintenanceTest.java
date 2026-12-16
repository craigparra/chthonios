package org.chthonios.iac.service.scope;

import java.util.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import static org.chthonios.iac.service.scope.ScopeDefinition.*;
import static org.chthonios.iac.service.scope.ScopeGraphTest.*;
import static org.junit.jupiter.api.Assertions.*;

class ScopeMaintenanceTest {
    static List<String> engines() { return ScopeDatabase.engines(); }
    final ScopeGraphTest f = new ScopeGraphTest();
    final TypeKey statement = new TypeKey("test.org/v1", "Statement");
    final TypeKey status = new TypeKey("test.org/v1", "Status");
    final Address refutations = scope("refutations");
    final Address overlap = scope("overlap");
    ScopeMaintenance maintenance;

    ScopeDatabase setup(String engine) throws Exception {
        var db = f.setup(engine);
        maintenance = new ScopeMaintenance(db.jdbc, f.limits, f.catalog, f.graph,
                new CandidateIndex(db.jdbc, f.limits, f.catalog));
        return db;
    }

    @AfterEach void clear() { f.clear(); }

    Address scope(String name) { return new Address(SCOPE, "one", name); }

    void define(Address address, Operation op, Sensitivity... sensitivity) throws Exception {
        f.activate(f.define(address, new ScopeDefinition(op, List.of(sensitivity))));
    }

    Rule rule(TypeKey type) { return new Rule(type, List.of("one"), List.of()); }
    Reference join() {
        return new Reference(rule(statement), "key", f.a, CLAIM, "one", new IndexedValue("key"));
    }

    void declarations() throws Exception {
        f.activate(f.define(f.a, f.select("one")));
        define(refutations, join());
    }

    Image image(TypeKey type, String id, String key) {
        return new Image(id, new Address(type, "one", id), f.mapper.readTree("{}"),
                Map.of("key", f.mapper.readTree(key)));
    }

    Change change(Image before, Image after) {
        return new Change(before == null ? "create" : after == null ? "delete" : "update",
                Optional.ofNullable(before), Optional.ofNullable(after));
    }

    void apply(Change... changes) throws Exception {
        f.run(() -> {
            var operation = f.coordinator.current();
            for (var delta : changes) operation.record(delta);
            maintenance.apply(operation);
            return null;
        });
    }

    UUID generation(Address scope) { return f.catalog.stamp(scope).generation(); }
    UUID revision(Address scope) { return f.catalog.stamp(scope).revision(); }
    Set<String> members(Address scope) {
        return Set.copyOf(f.db.jdbc.queryForList("select resource_id from scope_member where generation=?",
                String.class, Objects.requireNonNull(generation(scope))));
    }

    @ParameterizedTest @MethodSource("engines")
    void lastWitness(String engine) throws Exception {
        try (var db = setup(engine)) {
            declarations();
            var first = image(CLAIM, "first", "1");
            var second = image(CLAIM, "second", "1.0");
            var refutation = "refutation";
            apply(change(null, first), change(null, second), change(null, image(statement, refutation, "1")));
            var original = revision(refutations);
            apply(change(first, null));
            var afterFirstRemoval = members(refutations);
            assertEquals(Set.of(refutation), afterFirstRemoval);
            assertEquals(original, revision(refutations));
            apply(change(second, null));
            var afterLastRemoval = members(refutations);
            assertTrue(afterLastRemoval.isEmpty());
            assertNotEquals(original, revision(refutations));
        }
    }

    UUID tripleRevision() { return revision(f.a); }
    UUID compositeRevision() { return revision(overlap); }

    @ParameterizedTest @MethodSource("engines")
    void independentSensitivity(String engine) throws Exception {
        try (var db = setup(engine)) {
            var triple = new Sensitivity(CLAIM, List.of(List.of("triple")), List.of());
            define(f.a, f.select("one").operation(), triple);
            define(refutations, join());
            define(overlap, new Union(List.of(f.a, refutations)));
            var before = image(CLAIM, "a", "1");
            var after = new Image(before.id(), before.address(), f.mapper.readTree("{\"score\":2}"), before.indexes());
            apply(change(null, before));
            var oldTriple = tripleRevision();
            var oldScore = compositeRevision();
            apply(change(before, after));
            assertEquals(oldTriple, tripleRevision());
            assertNotEquals(oldScore, compositeRevision());
            apply(change(null, image(statement, "ref", "2")));
            apply(change(after, image(CLAIM, "a", "2")));
            assertEquals(oldTriple, tripleRevision());
            assertEquals(Set.of("ref"), members(refutations));
        }
    }

    int overlapCount() { return members(overlap).size(); }

    @ParameterizedTest @MethodSource("engines")
    void existingRefutation(String engine) throws Exception {
        try (var db = setup(engine)) {
            declarations();
            var all = scope("all");
            var both = scope("both");
            var only = scope("only");
            var chained = scope("chained");
            define(all, new Select(List.of(rule(statement))));
            define(overlap, new Union(List.of(all, refutations)));
            define(both, new Intersection(List.of(all, refutations)));
            define(only, new Exclusion(all, List.of(refutations)));
            define(chained, new Reference(rule(status), "key", both, statement, "one", new QualifiedName()));
            var untouchedId = "ref";
            var target = image(CLAIM, "a", "2");
            apply(change(null, image(statement, untouchedId, "2")), change(null, image(status, "next", "\"ref\"")));
            assertTrue(members(refutations).isEmpty());
            assertEquals(Set.of(untouchedId), members(only));
            var oldOverlap = revision(overlap);
            apply(change(null, target));
            assertTrue(members(refutations).contains(untouchedId));
            assertEquals(1, overlapCount());
            assertEquals(oldOverlap, revision(overlap));
            assertEquals(Set.of(untouchedId), members(both));
            assertTrue(members(only).isEmpty());
            assertEquals(Set.of("next"), members(chained));
            apply(change(target, null));
            assertTrue(members(chained).isEmpty());
            assertEquals(oldOverlap, revision(overlap));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void netMovesAndReplacement(String engine) throws Exception {
        try (var db = setup(engine)) {
            f.activate(f.define(f.a, f.select("one")));
            define(refutations, new Reference(rule(statement), "key", f.a, CLAIM, "one", new QualifiedName()));
            var ref = image(statement, "ref", "\"a\"");
            var target = image(CLAIM, "a", "null");
            var moved = new Image("a", new Address(CLAIM, "two", "a"), target.body(), target.indexes());
            var replacement = new Image("replacement", target.address(), target.body(), target.indexes());
            apply(change(null, ref), change(null, target));
            var initial = revision(refutations);
            apply(change(target, moved), change(null, replacement));
            assertEquals(Set.of("ref"), members(refutations));
            assertEquals(initial, revision(refutations));
            apply(change(replacement, null));
            assertTrue(members(refutations).isEmpty());
            var removed = revision(refutations);
            apply(change(moved, target), change(target, moved));
            assertEquals(removed, revision(refutations));
            apply(change(moved, target));
            assertEquals(Set.of("ref"), members(refutations));
            assertNotEquals(removed, revision(refutations));
            var before = revision(refutations);
            assertThrows(IllegalStateException.class, () -> f.run(() -> {
                apply(change(target, null));
                throw new IllegalStateException("abort");
            }));
            assertEquals(before, revision(refutations));
            assertEquals(Set.of("ref"), members(refutations));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void sourceMovesAndScalarKeys(String engine) throws Exception {
        try (var db = setup(engine)) {
            declarations();
            var ref = image(statement, "ref", "null");
            var changed = image(statement, "ref", "\"1\"");
            var target = image(CLAIM, "claim", "1");
            apply(change(null, ref), change(null, image(CLAIM, "other", "null")), change(null, target));
            assertTrue(members(refutations).isEmpty());
            apply(change(ref, changed));
            assertTrue(members(refutations).isEmpty());
            apply(change(target, image(CLAIM, "claim", "\"1\"")));
            assertEquals(Set.of("ref"), members(refutations));
            var moved = new Image("ref", new Address(statement, "two", "ref"), ref.body(), changed.indexes());
            apply(change(changed, moved));
            assertTrue(members(refutations).isEmpty());
            apply(change(null, image(CLAIM, "another", "\"1\"")));
            assertTrue(members(refutations).isEmpty());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void partitionFence(String engine) throws Exception {
        try (var db = setup(engine)) {
            declarations();
            define(overlap, new Union(List.of(f.a, refutations)));
            f.activate(f.define(f.b, f.select("two")));
            var unchanged = f.catalog.stamp(f.b);
            var previous = generation(overlap);
            f.limits.setWork(2);
            apply(change(null, image(CLAIM, "a", "1")));
            assertNull(generation(f.a));
            assertNull(generation(refutations));
            assertNull(generation(overlap));
            assertFalse(maintenance.pinned(previous));
            assertTrue(new ScopeStore(db.jdbc).current(overlap).isEmpty());
            assertEquals(unchanged, f.catalog.stamp(f.b));
            f.limits.setWork(4096);
            f.activate(f.catalog.stamp(f.a));
            assertNotNull(generation(f.a));
            assertNull(generation(overlap));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void expansionOverflow(String engine) throws Exception {
        try (var db = setup(engine)) {
            declarations();
            define(overlap, new Union(List.of(f.a, refutations)));
            var independent = scope("unrelated");
            define(independent, new Select(List.of(rule(status))));
            var unaffected = f.catalog.stamp(independent);
            var old = generation(overlap);
            var creates = new ArrayList<Change>();
            for (int i=0; i<50; i++) creates.add(change(null, image(statement, "ref" + i, "1")));
            apply(creates.toArray(Change[]::new));
            f.limits.setWork(50);
            apply(change(null, image(CLAIM, "a", "1")));
            assertTrue(maintenance.pinned(old));
            assertNull(generation(f.a));
            assertNull(generation(refutations));
            assertNull(generation(overlap));
            assertEquals(unaffected, f.catalog.stamp(independent));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void predicateBudget(String engine) throws Exception {
        try (var db = setup(engine)) {
            var values = new ArrayList<tools.jackson.databind.JsonNode>();
            for (int i=0; i<20; i++) values.add(f.mapper.valueToTree(i));
            var predicate = new ScopePredicate(ScopePredicate.Source.INDEX, "key", ScopePredicate.Scalar.NUMBER,
                    ScopePredicate.Operator.IN, values);
            define(f.a, new Select(List.of(new Rule(CLAIM, List.of("one"), List.of(predicate)))));
            var candidates = new CandidateIndex(db.jdbc, f.limits, f.catalog);
            f.limits.setWork(12);
            assertThrows(CandidateIndex.Overflow.class, () -> candidates.lookup(change(null, image(CLAIM, "a", "19"))));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void seedAndReplay(String engine) throws Exception {
        try (var db = setup(engine)) {
            declarations();
            var root = f.catalog.stamp(refutations).instance();
            var shadows = new HashMap<UUID,UUID>();
            var ref = image(statement, "ref", "1");
            var target = image(CLAIM, "claim", "1");
            f.run(() -> {
                for (var id : f.graph.dependencies(root)) {
                    var shadow = UUID.randomUUID();
                    db.jdbc.update("insert into scope_generation values(?,?,?)", shadow, id, f.catalog.stamp(id).definition());
                    maintenance.pin(id, shadow);
                    shadows.put(id, shadow);
                }
                UUID owner = shadows.get(root);
                db.jdbc.update("""
                        update scope_instance set building_generation=?,recovery_state='Building' where instance=?
                        """, owner,root);
                db.jdbc.update("""
                        insert into scope_checkpoint(generation,capture_cursor,inputs,producer_version)
                        select ?,0,'{}',producer_version from scope_runtime
                        """,owner);
                shadows.values().forEach(generation ->
                        db.jdbc.update("insert into scope_shadow values(?,?)",generation,owner));
                maintenance.seed(root, shadows, List.of(change(null, ref)));
                maintenance.seed(root, shadows, List.of(change(null, target)));
                return null;
            });
            assertTrue(members(refutations).isEmpty());
            assertEquals(List.of("ref"), db.jdbc.queryForList("select resource_id from scope_member where generation=?",
                    String.class, shadows.get(root)));
            f.run(() -> {
                maintenance.seed(root, shadows, List.of(change(target, null)));
                return null;
            });
            assertTrue(db.jdbc.queryForList("select resource_id from scope_member where generation=?",
                    String.class, shadows.get(root)).isEmpty());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void failedFenceRollsBackWrite(String engine) throws Exception {
        try (var db = setup(engine)) {
            declarations();
            var previous = f.catalog.stamp(refutations);
            db.jdbc.execute("alter table scope_fence add constraint hold_partition check(fence_key not like 'partition:%' or epoch=0)");
            f.limits.setWork(1);
            assertThrows(org.springframework.dao.DataAccessException.class, () -> f.run(() -> {
                db.jdbc.update("insert into scope_audit values ('issue', 1, 'data')");
                apply(change(null, image(CLAIM, "a", "1")));
                return null;
            }));
            assertEquals(previous, f.catalog.stamp(refutations));
            assertTrue(db.jdbc.queryForList("select 1 from scope_audit where operation_id='issue'").isEmpty());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void wrongOwnerCannotPin(String engine) throws Exception {
        try (var db = setup(engine)) {
            declarations();
            var shadow = UUID.randomUUID();
            var owner = f.catalog.stamp(refutations);
            db.jdbc.update("insert into scope_generation values(?,?,?)", shadow, owner.instance(), owner.definition());
            assertThrows(IllegalArgumentException.class, () -> f.run(() -> {
                maintenance.pin(f.catalog.stamp(f.a).instance(), shadow);
                return null;
            }));
            assertFalse(maintenance.pinned(shadow));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void overlappingPartitionChecksShareBudget(String engine) throws Exception {
        try (var db = setup(engine)) {
            f.activate(f.define(f.a, f.select("one")));
            var side = scope("side");
            var rules = new ArrayList<Rule>();
            for (int i = 0; i < 16; i++) rules.add(rule(new TypeKey("test.org/v1", "Side" + i)));
            define(side, new Select(rules));
            define(overlap, new Union(List.of(f.a, side)));
            var unaffected = f.catalog.stamp(side);
            var old = generation(overlap);
            // Discovery and evaluation take 20 units. The changed input has 2 pins,
            // its union 18 and the side input 17. Neither branch alone exceeds 41.
            f.limits.setWork(41);
            apply(change(null, new Image("target", new Address(CLAIM, "one", "target"),
                    f.mapper.readTree("{}"), Map.of())));
            assertNull(generation(overlap));
            assertNull(generation(f.a));
            assertTrue(maintenance.pinned(old));
            assertEquals(unaffected, f.catalog.stamp(side));
        }
    }
}
