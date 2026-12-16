package org.chthonios.iac.service.scope;

import java.util.*;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.iac.model.core.AliasesSpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import static org.chthonios.iac.service.scope.ScopeCatalog.*;
import static org.chthonios.iac.service.scope.PolicyRule.*;
import static org.chthonios.iac.service.scope.ScopePredicate.*;
import static org.junit.jupiter.api.Assertions.*;

class ScopePolicyTest {
    static List<String> engines() { return ScopeDatabase.engines(); }
    final ScopeGraphTest f = new ScopeGraphTest();
    final Address ledger = f.a, orders = f.b;
    final TypeKey decision = new TypeKey("test.org/v1", "Decision");
    final Address source = new Address(decision, "one", "order");
    final Address destination = new Address(decision, "two", "renamed");
    final Address policy = new Address(POLICY, "", "protect");
    final Address binding = new Address(POLICY_BINDING, "", "attach");
    final State any = new State(Presence.ANY, List.of());
    final State absent = new State(Presence.ABSENT, List.of());

    @AfterEach void clear() { f.clear(); }

    void configure() throws Exception {
        f.signIn("admin");
        f.activate(f.define(ledger, f.select("one")));
        f.activate(f.define(orders, f.select("two")));
        create(policy(policy, new ScopePolicy(List.of(ledger))));
    }

    void apply(Change change) throws Exception {
        f.run(() -> { f.catalog.apply(change); return null; });
    }

    void create(Image image) throws Exception { apply(change("create", null, image)); }

    Change change(String verb, Image before, Image after) {
        return new Change(verb, Optional.ofNullable(before), Optional.ofNullable(after));
    }

    Request request(String verb, Address target) {
        return new Request(UUID.randomUUID().toString(), verb, target, Optional.empty(), false);
    }

    Image attach(Address key, Address ref, PolicyRule... rules) {
        return policyBinding(key, new ScopePolicy.Binding(ref, List.of(rules)));
    }

    PolicyRule rule(String verb, TypeKey type, String ns) {
        return new PolicyRule(verb, type, ns, null, any, any);
    }

    Image row(Address key, String status) {
        var body = f.mapper.createObjectNode();
        body.putObject("spec").put("state", status);
        return new Image("id", key, body, Map.of());
    }

    State status(String status) {
        return new State(Presence.PRESENT, List.of(new Field(List.of("spec", "state"), Scalar.STRING,
                Operator.EQUALS, List.of(f.mapper.valueToTree(status)))));
    }

    Set<Address> required(Request request, Change... changes) throws Exception {
        return f.coordinator.run(request, () -> {
            var op = f.coordinator.current();
            for (var change : changes) op.record(change);
            return new ScopeRequirements(f.catalog.policies()).required(op);
        });
    }

    @ParameterizedTest @MethodSource("engines")
    void alias(String engine) throws Exception {
        try (var db = f.setup(engine)) {
            configure();
            create(attach(binding, policy, rule("*", new TypeKey("*", "*"), "*")));
            for (String kind : List.of("ResourceScope", "ResourceScopeBinding", "ResourceScopePolicy", "ResourceScopePolicyBinding")) {
                String alias = "short-" + kind;
                insertAliases(alias.toLowerCase(Locale.ROOT), new AliasesSpec(SCOPE.apiVersion(), kind, List.of(alias)));
                for (String spelling : List.of(alias.toUpperCase(Locale.ROOT), kind.toLowerCase(Locale.ROOT))) {
                    var target = new TypeKey(SCOPE.apiVersion(), spelling);
                    var key = new Address(POLICY_BINDING, "", "invalid");
                    assertThrows(IllegalArgumentException.class, () -> create(attach(key, policy, rule("*", target, "*"))));
                    var wildcardAdminRequirements = required(request("delete", new Address(target, "one", "x")));
                    assertTrue(wildcardAdminRequirements.isEmpty());
                }
                var foreign = new Address(new TypeKey("foreign.org/v1", kind), "one", "x");
                assertEquals(Set.of(ledger), required(request("delete", foreign)));
            }
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void transition(String engine) throws Exception {
        try (var db = f.setup(engine)) {
            configure();
            var other = new Address(POLICY, "one", "local");
            create(policy(other, new ScopePolicy(List.of(orders))));
            create(attach(binding, policy, new PolicyRule("update", decision, "one", "order",
                    status("Pending"), status("Approved"))));
            create(attach(new Address(POLICY_BINDING, "one", "local"), other, rule("patch", decision, "one")));
            var pending = row(source, "Pending");
            var processing = row(source, "Processing");
            var approved = row(source, "Approved");
            var first = change("update", pending, processing);
            var second = change("update", processing, approved);
            assertEquals(Set.of(), required(request("approve", null), first));
            var matchesNetPendingToApproved = required(request("approve", null), first, second).equals(Set.of(ledger));
            assertTrue(matchesNetPendingToApproved);
            var parent = request("approve", new Address(decision, "two", "parent"));
            var requirementsAcrossPatchAndParentVerb = f.coordinator.run(parent, () -> {
                var op = f.coordinator.current();
                op.include(request("patch", source));
                op.record(first);
                op.record(second);
                return new ScopeRequirements(f.catalog.policies()).required(op);
            });
            assertEquals(Set.of(ledger, orders), requirementsAcrossPatchAndParentVerb);
            create(attach(new Address(POLICY_BINDING, "one", "middle"), other,
                    new PolicyRule("update", decision, "one", null, status("Pending"), status("Processing"))));
            assertEquals(Set.of(ledger, orders), required(parent, first, second));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void move(String engine) throws Exception {
        try (var db = f.setup(engine)) {
            configure();
            var other = new Address(POLICY, "two", "local");
            create(policy(other, new ScopePolicy(List.of(orders))));
            create(attach(binding, policy, rule("move", decision, "one")));
            create(attach(new Address(POLICY_BINDING, "two", "local"), other,
                    new PolicyRule("update", decision, "two", "renamed", any, any)));
            var move = change("move", row(source, "Pending"), row(destination, "Pending"));
            var parent = request("approve", null);
            var required = required(parent, move);
            var unionOfSourceAndDestination = Set.of(ledger, orders);
            assertEquals(unionOfSourceAndDestination, required);
            apply(change("delete", policy(policy, new ScopePolicy(List.of(ledger))), null));
            assertThrows(UnavailablePolicy.class, () -> required(parent, move));
            create(policy(policy, new ScopePolicy(List.of(orders))));
            assertThrows(UnavailablePolicy.class, () -> required(parent, move));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void wholeStatesAndOwnership(String engine) throws Exception {
        try (var db = f.setup(engine)) {
            configure();
            var missing = new State(Presence.ANY, List.of(new Field(List.of("missing"), Scalar.STRING,
                    Operator.DOES_NOT_EXIST, List.of())));
            var key = new Address(POLICY_BINDING, "one", "local");
            assertThrows(IllegalArgumentException.class, () -> create(attach(key, policy, rule("*", decision, "*"))));
            assertThrows(IllegalArgumentException.class, () -> create(attach(binding, policy, rule("*", decision, null))));
            create(attach(key, policy, new PolicyRule("create", decision, null, null, missing, any),
                    new PolicyRule("delete", decision, "one", null, any, missing)));
            var created = change("create", null, row(source, "Pending"));
            var deleted = change("delete", row(source, "Pending"), null);
            var parent = request("approve", null);
            assertTrue(required(parent, created, deleted).isEmpty());
            create(attach(binding, policy, new PolicyRule("create", decision, "one", null, absent, missing),
                    new PolicyRule("delete", decision, "one", null, missing, absent)));
            assertEquals(Set.of(ledger), required(parent, created));
            assertEquals(Set.of(ledger), required(parent, deleted));
            assertTrue(required(parent, change("create", null, row(destination, "Pending"))).isEmpty());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void repair(String engine) throws Exception {
        try (var db = f.setup(engine)) {
            configure();
            var original = attach(binding, policy, rule("*", new TypeKey("*", "*"), "*"));
            create(original);
            f.run(() -> { f.catalog.delete(ledger); return null; });
            f.activate(f.define(ledger, f.select("one")));
            var business = request("update", source);
            assertThrows(UnavailablePolicy.class, () -> required(business));
            f.protect("default");
            f.signIn("reader");
            var delete = change("delete", original, null);
            assertThrows(UnauthorisedAccessException.class, () -> apply(delete));
            f.signIn("admin");
            var voluntary = new Request("repair", "delete", binding, Optional.of("expired"), false);
            assertThrows(InvalidBasis.class, () -> f.coordinator.run(voluntary, () -> {
                var op = f.coordinator.current();
                f.catalog.apply(delete);
                var requirements = new ScopeRequirements(f.catalog.policies()).required(op);
                assertTrue(requirements.isEmpty());
                return verify(op.request().token().orElseThrow(), requirements);
            }));
            assertThrows(UnavailablePolicy.class, () -> f.coordinator.run(business, () -> {
                f.catalog.apply(delete);
                return new ScopeRequirements(f.catalog.policies()).required(f.coordinator.current());
            }));
            apply(delete);
            assertTrue(required(business).isEmpty());
            assertEquals(List.of("admin"), db.jdbc.queryForList(
                    "select actor from scope_admin_audit where kind='ResourceScopePolicyBinding' and verb='delete'", String.class));
        }
    }

    List<Stamp> verify(String token, Set<Address> required) throws Exception {
        var service = new BasisService(f.coordinator, new ScopeStore(f.db.jdbc), f.authority, f.graph, f.limits,
                new BasisRecords(f.db.jdbc, f.limits, "service", "tenant", java.time.Duration.ofMinutes(15)));
        return service.verify(token, required);
    }

    @ParameterizedTest @MethodSource("engines")
    void preserveOriginalAliasAndMoveVerb(String engine) throws Exception {
        try (var db = f.setup(engine)) {
            configure();
            var original = new AliasesSpec(decision.apiVersion(), "Decision", List.of("dec"));
            insertAliases("decisions", original);
            var alias = new TypeKey(decision.apiVersion(), "dec");
            create(attach(binding, policy, new PolicyRule("move", alias, "one", null,
                    status("Pending"), status("Approved")), rule("submit", alias, "one")));
            var first = change("move", row(source, "Pending"), row(destination, "Processing"));
            var second = change("update", row(destination, "Processing"), row(destination, "Approved"));
            var parent = request("run", null);
            assertEquals(Set.of(ledger), required(parent, first, second));
            var request = request("submit", new Address(alias, "one", "order"));
            assertEquals(Set.of(ledger), f.coordinator.run(request, () -> {
                var op = f.coordinator.current();
                var row = db.jdbc.queryForMap("select * from resources where kind='aliases'");
                db.jdbc.update("delete from resources where kind='aliases'");
                var deletion = change("delete", RepositoryParticipation.stored(row), null);
                op.record(deletion);
                f.catalog.apply(deletion);
                return new ScopeRequirements(f.catalog.policies()).required(op);
            }));
            assertTrue(required(request).isEmpty());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void bucketAndPreview(String engine) throws Exception {
        try (var db = f.setup(engine)) {
            configure();
            f.limits.setBucket(1);
            var original = attach(binding, policy, rule("submit", decision, "one"));
            create(original);
            var extra = new Address(POLICY_BINDING, "one", "extra");
            assertThrows(IllegalArgumentException.class, () -> create(attach(extra, policy, rule("submit", decision, "one"))));
            create(attach(extra, policy, new PolicyRule("submit", decision, "one", "order", any, any)));
            var key = new Address(decision, "one", "other");
            assertEquals(Set.of(ledger), required(request("submit", key)));
            var preview = new Request("preview", "delete", binding, Optional.empty(), true);
            f.coordinator.run(preview, () -> { f.catalog.apply(change("delete", original, null)); return null; });
            assertEquals(Set.of(ledger), required(request("submit", key)));
            assertTrue(db.jdbc.queryForList("select 1 from scope_admin_audit where operation_id='preview'").isEmpty());
            var edited = new ScopePolicy(List.of(orders));
            apply(change("update", policy(policy, new ScopePolicy(List.of(ledger))), policy(policy, edited)));
            assertEquals(Set.of(orders), required(request("submit", key)));
            assertTrue(required(request("submit", destination)).isEmpty());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void requestedParentAndNestedWrite(String engine) throws Exception {
        try (var db = f.setup(engine)) {
            configure();
            f.insert(decision.apiVersion(), "Decision", "one", "order", Map.of("state", "Pending"), null);
            var local = new Address(POLICY, "two", "local");
            create(policy(local, new ScopePolicy(List.of(orders))));
            create(attach(binding, policy, new PolicyRule("submit", decision, "one", "order",
                    status("Pending"), status("Pending"))));
            create(attach(new Address(POLICY_BINDING, "two", "local"), local, rule("update", decision, "two")));
            var child = change("update", row(destination, "Pending"), row(destination, "Approved"));
            var parent = request("submit", source);
            assertEquals(Set.of(ledger, orders), required(parent, child));
            assertEquals(Set.of(orders), required(request("update", source), child));
            assertEquals(1, f.run(() -> f.catalog.policies().match(parent, child)).size());
        }
    }

    void insertAliases(String name, AliasesSpec spec) throws Exception {
        f.run(() -> {
            f.insert(SCOPE.apiVersion(), "Aliases", "", name, spec, null);
            var row = f.db.jdbc.queryForMap("select * from resources where kind='aliases' and name=?", name);
            var creation = change("create", null, RepositoryParticipation.stored(row));
            f.coordinator.current().record(creation);
            f.catalog.apply(creation);
            return null;
        });
    }

    @ParameterizedTest @MethodSource("engines")
    void storedKindCannotBecomeAdministrativeAlias(String engine) throws Exception {
        try (var db = f.setup(engine)) {
            configure();
            var actual = new Address(new TypeKey(SCOPE.apiVersion(), "Resource"), "one", "x");
            create(attach(binding, policy, rule("*", new TypeKey("*", "*"), "*")));
            insertAliases("mask", new AliasesSpec(SCOPE.apiVersion(), "ResourceScope", List.of("resource")));
            var direct = request("update", actual);
            var write = change("update", row(actual, "Pending"), row(actual, "Approved"));
            assertEquals(Set.of(ledger), required(direct, write));
            assertEquals(1, f.run(() -> f.catalog.policies().match(direct, write)).size());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void storedKindCannotBecomeOtherBusinessAlias(String engine) throws Exception {
        try (var db = f.setup(engine)) {
            configure();
            create(attach(binding, policy, rule("update", decision, "one")));
            insertAliases("mask", new AliasesSpec(decision.apiVersion(), "Order", List.of("decision")));
            var direct = request("update", source);
            var write = change("update", row(source, "Pending"), row(source, "Approved"));
            assertEquals(Set.of(ledger), required(direct, write));
            assertEquals(1, f.run(() -> f.catalog.policies().match(direct, write)).size());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void repairIgnoresUnrelatedAliases(String engine) throws Exception {
        try (var db = f.setup(engine)) {
            configure();
            var original = attach(binding, policy, rule("*", new TypeKey("*", "*"), "*"));
            create(original);
            var names = java.util.stream.IntStream.range(0, 100).mapToObj(i -> "unrelated-" + i).toList();
            insertAliases("many", new AliasesSpec("other.org/v1", "Item", names));
            f.limits.setWork(32);
            f.protect("default");
            f.coordinator.run(request("delete", binding), () -> {
                f.catalog.apply(change("delete", original, null));
                assertTrue(new ScopeRequirements(f.catalog.policies()).required(f.coordinator.current()).isEmpty());
                return null;
            });
            assertTrue(required(request("update", source)).isEmpty());
            assertEquals(List.of("admin"), db.jdbc.queryForList(
                    "select actor from scope_admin_audit where kind='ResourceScopePolicyBinding' and verb='delete'", String.class));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void patchVerbStillAppliesToStoredKind(String engine) throws Exception {
        try (var db = f.setup(engine)) {
            configure();
            create(attach(binding, policy, rule("patch", decision, "one")));
            insertAliases("mask", new AliasesSpec(decision.apiVersion(), "Order", List.of("decision")));
            var patch = request("patch", source);
            var write = change("update", row(source, "Pending"), row(source, "Approved"));
            assertEquals(Set.of(ledger), required(patch, write));
            assertEquals(1, f.run(() -> f.catalog.policies().match(patch, write)).size());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void bootstrapAndReplaceAliases(String engine) throws Exception {
        try (var db = f.setup(engine)) {
            configure();
            create(attach(binding, policy, rule("submit", decision, "one")));
            // Simulate a database with existing aliases awaiting the first deployment.
            db.jdbc.update("update scope_runtime set aliases_ready=false");
            f.limits.setPage(1);
            for (var name : List.of("a", "b", "c")) {
                f.insert(SCOPE.apiVersion(), "Aliases", "", name,
                        new AliasesSpec(decision.apiVersion(), decision.kind(), List.of(name)), null);
            }
            var submit = request("submit", new Address(new TypeKey(decision.apiVersion(), "b"), "one", "order"));
            assertThrows(IllegalStateException.class, () -> required(submit));
            f.catalog.checkProducers();
            f.catalog.checkProducers();
            assertEquals(3, db.jdbc.queryForObject("select count(*) from scope_policy_alias", Integer.class));
            assertEquals(Set.of(ledger), required(submit));
            f.coordinator.run(submit, () -> {
                var before = db.jdbc.queryForMap("select * from resources where kind='aliases' and name='b'");
                db.jdbc.update("update resources set spec=? where id=?", f.mapper.writeValueAsBytes(
                        new AliasesSpec(decision.apiVersion(), "Other", List.of("b"))), before.get("id"));
                var after = db.jdbc.queryForMap("select * from resources where id=?", before.get("id"));
                var edit = change("update", RepositoryParticipation.stored(before), RepositoryParticipation.stored(after));
                f.coordinator.current().record(edit);
                f.catalog.apply(edit);
                assertEquals(Set.of(ledger), new ScopeRequirements(f.catalog.policies()).required(f.coordinator.current()));
                return null;
            });
            assertTrue(required(submit).isEmpty());
        }
    }
}
