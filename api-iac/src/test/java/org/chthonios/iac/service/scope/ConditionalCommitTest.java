package org.chthonios.iac.service.scope;

import java.sql.SQLException;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.iac.model.core.AliasesSpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import static org.chthonios.iac.service.scope.ScopeCatalog.*;
import static org.chthonios.iac.service.scope.ScopeWriterTest.*;
import static org.junit.jupiter.api.Assertions.*;

class ConditionalCommitTest {
    static List<String> engines() { return ScopeDatabase.engines(); }
    final ScopeWriterTest w = new ScopeWriterTest();
    final ScopeGraphTest f = w.f;
    final TypeKey type = new TypeKey(API, KIND);
    final Address target = new Address(type, "one", "decision");
    final Address policy = new Address(POLICY, "", "gate");
    final Address binding = new Address(POLICY_BINDING, "", "attach");
    final PolicyRule.State any = new PolicyRule.State(PolicyRule.Presence.ANY, List.of());
    final byte[] input = {1,2};
    BasisService bases;
    ConditionalCommit commits;
    Basis basis;
    Image attachment;

    @AfterEach void clear() { w.clear(); }

    ScopeDatabase setup(String engine) throws Exception {
        var db = w.setup(engine);
        f.signIn("admin");
        bases = w.bases;
        commits = w.commits;
        basis = bases.acquire(Set.of(f.a));
        f.apply(null, policy(policy, new ScopePolicy(List.of(f.a))));
        attachment = policyBinding(binding, new ScopePolicy.Binding(policy, List.of(
                new PolicyRule("*", type, "one", "decision", any, any))));
        return db;
    }

    Request request(String id, Basis observation, boolean preview) {
        return new Request(id, "approve", target, Optional.ofNullable(observation).map(Basis::token), preview);
    }

    void attach() throws Exception { f.apply(null, attachment); }
    int decisions() { return f.db.jdbc.queryForObject("select count(*) from resources where name='decision'", Integer.class); }
    boolean commit(String id) throws Exception {
        try {
            commits.execute(request(id, basis, false), input, () -> { w.service.create(w.item("decision")); return null; });
            return true;
        } catch (InvalidBasis denied) { return false; }
    }
    boolean firstCommit() throws Exception { return commit("first"); }
    boolean reuseOldBasis() throws Exception { return commit("second"); }

    @ParameterizedTest @MethodSource("engines")
    void selfInvalidation(String engine) throws Exception {
        try (var db = setup(engine)) {
            attach();
            assertTrue(firstCommit());
            assertFalse(reuseOldBasis());
            assertEquals(1, decisions());
            assertEquals(1, w.publications());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void omission(String engine) throws Exception {
        try (var db = setup(engine)) {
            attach();
            var originalState = w.state();
            assertThrows(InvalidBasis.class, () -> w.service.insertOrUpdate(
                    List.of(w.item("other"), w.item("decision")), false, EMPTY));
            assertThrows(InvalidBasis.class, () -> w.repository.storeResource(w.item("decision"), false));
            var afterRejectedCommit = w.state();
            assertEquals(originalState, afterRejectedCommit);
            assertEquals(0, w.publications());
            assertTrue(db.jdbc.queryForList("select 1 from resources").isEmpty());
        }
    }

    boolean repair(boolean mixed) throws Exception {
        try {
            f.coordinator.run(new Request("repair", "delete", binding, Optional.empty(), false), () -> {
                f.catalog.apply(new Change("delete", Optional.of(attachment), Optional.empty()));
                if (mixed) w.repository.storeResource(w.item("decision"));
                return null;
            });
            return true;
        } catch (UnauthorisedAccessException denied) { return false; }
    }
    boolean mixedRepairAndBusinessWrite() throws Exception { return repair(true); }
    boolean standaloneAuthorisedRepair() throws Exception { return repair(false); }
    boolean audited() {
        return List.of("admin").equals(f.db.jdbc.queryForList(
                "select actor from scope_admin_audit where operation_id='repair'", String.class));
    }

    @ParameterizedTest @MethodSource("engines")
    void repair(String engine) throws Exception {
        try (var db = setup(engine)) {
            attach();
            f.run(() -> { f.catalog.delete(f.a); return null; });
            f.protect("default");
            f.signIn("reader");
            assertFalse(repair(false));
            f.signIn("admin");
            assertFalse(mixedRepairAndBusinessWrite());
            assertEquals(0, decisions());
            assertTrue(standaloneAuthorisedRepair());
            assertTrue(audited());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void expiredVoluntary(String engine) throws Exception {
        try (var db = setup(engine)) {
            var shortLived = new BasisService(f.coordinator, new ScopeStore(db.jdbc), f.authority, f.graph, f.limits,
                    new BasisRecords(db.jdbc, f.limits, "service", "tenant", Duration.ofMillis(20)));
            basis = shortLived.acquire(Set.of(f.a));
            while (Instant.now().isBefore(basis.expiresAt())) Thread.sleep(1);
            assertThrows(InvalidBasis.class, () -> f.coordinator.run(request("expired", basis, false), () -> fail()));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void staleExtra(String engine) throws Exception {
        try (var db = setup(engine)) {
            attach();
            f.activate(f.define(f.b, f.select("two")));
            basis = bases.acquire(Set.of(f.a, f.b));
            db.jdbc.update("update scope_instance set revision=? where name='b'", UUID.randomUUID());
            assertFalse(firstCommit());
            assertEquals(0, decisions());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void conditionWithoutObserve(String engine) throws Exception {
        try (var db = setup(engine)) {
            f.protect("default","observe");
            f.signIn("reader");
            assertThrows(InvalidBasis.class, () -> f.run(() -> bases.verify(basis.token(), Set.of())));
            assertFalse(firstCommit());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void preview(String engine) throws Exception {
        try (var db = setup(engine)) {
            var original = w.state();
            attachment = policyBinding(binding, new ScopePolicy.Binding(policy, List.of(new PolicyRule("create", type,
                    "one", "decision", new PolicyRule.State(PolicyRule.Presence.ABSENT, List.of()),
                    new PolicyRule.State(PolicyRule.Presence.PRESENT, List.of())))));
            attach();
            assertThrows(InvalidBasis.class, () -> w.service.create(w.item("decision"), true));
            var receipt = commits.execute(request("id", basis, true), input, () -> {
                w.service.create(w.item("decision"), true);
                assertEquals(1, decisions());
                return null;
            });
            assertTrue(receipt.isEmpty());
            assertEquals(0, decisions());
            assertEquals(0, w.publications());
            assertEquals(original, w.state());
            assertTrue(db.jdbc.queryForList("select 1 from scope_receipt").isEmpty());
            assertTrue(commit("id"));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void retry(String engine) throws Exception {
        try (var db = setup(engine)) {
            attach();
            var attempts = new AtomicInteger();
            var request = request("op", basis, false);
            var result = commits.execute(request, input, () -> {
                w.service.create(w.item("decision"));
                if (attempts.incrementAndGet() == 1) throw new SQLException("conflict", "40001");
                return null;
            });
            assertTrue(result.isPresent());
            assertEquals(2, attempts.get());
            assertEquals(result, commits.execute(request, input, () -> fail()));
            assertEquals(1, w.publications());
            assertEquals(1, decisions());
            assertThrows(InvalidBasis.class, () -> commits.execute(request, new byte[]{3}, () -> fail()));
            assertThrows(InvalidBasis.class, () -> commits.execute(request("op", bases.acquire(Set.of(f.a)), false), input, () -> fail()));
            var changed = new Request("op", "approve", f.b, request.token(), false);
            assertThrows(InvalidBasis.class, () -> commits.execute(changed, input, () -> fail()));
            f.signIn("reader");
            assertThrows(InvalidBasis.class, () -> commits.execute(request, input, () -> fail()));
            f.signIn("admin");
            f.protect("default", "create");
            db.jdbc.update("update resources set spec=? where kind='rolebinding'", f.mapper.writeValueAsBytes(
                    Map.of("subjects", List.of(Map.of("kind","User","name","other","apiGroup","rbac.chthonios.org")),
                    "roleRef", Map.of("kind","Role","name","root","apiGroup","rbac.chthonios.org"))));
            assertThrows(UnauthorisedAccessException.class, () -> commits.execute(request, input, () -> fail()));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void unchangedParentAndIdenticalAliases(String engine) throws Exception {
        try (var db = setup(engine)) {
            w.repository.storeResource(w.item("decision"));
            var present = new PolicyRule.State(PolicyRule.Presence.PRESENT, List.of());
            attachment = policyBinding(binding, new ScopePolicy.Binding(policy, List.of(
                    new PolicyRule("approve", type, "one", "decision", present, present))));
            attach();
            for (var name : List.of("first", "second")) {
                var spec = new AliasesSpec(API, "ResourceScope", List.of("resource"));
                f.insert(API, "Aliases", "", name, spec, null);
                var row = db.jdbc.queryForMap("select * from resources where name=?", name);
                f.apply(null, RepositoryParticipation.stored(row));
                assertThrows(InvalidBasis.class, () -> f.coordinator.run(request("id", null, false),
                        () -> w.repository.storeResource(w.item("child"))));
                assertTrue(db.jdbc.queryForList("select 1 from resources where name='child'").isEmpty());
            }
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void isolation(String engine) throws Exception {
        try (var db = setup(engine)) {
            var tx = (TransactionTemplate) ReflectionTestUtils.getField(f.coordinator, "transaction");
            tx.setIsolationLevel(TransactionTemplate.ISOLATION_READ_COMMITTED);
            assertThrows(IllegalStateException.class, () -> f.coordinator.run(request("id", basis, false), () -> fail()));
        }
    }

    // Both actors use a different connection. Stop the first after staging and
    // force the other to queue on its fence. The second can only see its commit.
    private boolean ordered(Request first, Callable<Void> stage, Callable<Boolean> second) throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var competing = new CountDownLatch(1);
        try (var threads = Executors.newFixedThreadPool(2)) {
            var owner = threads.submit(() -> {
                f.signIn("admin");
                return f.coordinator.run(first, () -> {
                    stage.call();
                    entered.countDown();
                    assertTrue(release.await(15, TimeUnit.SECONDS));
                    return true;
                });
            });
            assertTrue(entered.await(15, TimeUnit.SECONDS));
            var contender = threads.submit(() -> {
                f.signIn("admin");
                competing.countDown();
                return second.call();
            });
            try {
                assertTrue(competing.await(10, TimeUnit.SECONDS));
                assertThrows(TimeoutException.class, () -> contender.get(100, TimeUnit.MILLISECONDS));
            } finally {
                release.countDown();
            }
            assertTrue(owner.get(15, TimeUnit.SECONDS));
            return contender.get(15, TimeUnit.SECONDS);
        }
    }

    Request aggregate() { return new Request("admin", "batch", null, Optional.empty(), false); }

    @ParameterizedTest @MethodSource("engines")
    void memberFirst(String engine) throws Exception {
        try (var db = setup(engine)) {
            attach();
            assertFalse(ordered(aggregate(), () -> {
                w.repository.storeResource(w.item("objection"));
                return null;
            }, this::firstCommit));
            assertEquals(0, decisions());
            assertEquals(0, w.publications());
            assertEquals(1, w.committedMembers().size());
            assertFalse(reuseOldBasis());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void decisionFirst(String engine) throws Exception {
        try (var db = setup(engine)) {
            attach();
            var billing = w.item("other");
            billing.getMetadata().setNamespace("billing");
            w.repository.storeResource(billing);
            assertEquals(basis.entries().getFirst(), w.state());
            assertTrue(ordered(request("decision", basis, false), () -> {
                w.repository.storeResource(w.item("decision"));
                return null;
            }, () -> {
                w.repository.storeResource(w.item("objection"));
                return true;
            }));
            assertEquals(1, decisions());
            assertEquals(0, w.publications());
            assertEquals(2, w.committedMembers().size());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void concurrentBindingCreation(String engine) throws Exception {
        try (var db = setup(engine)) {
            assertFalse(ordered(aggregate(), () -> { attach(); return null; }, () -> {
                assertThrows(InvalidBasis.class, () -> w.repository.storeResource(w.item("decision")));
                return false;
            }));
            assertEquals(0, decisions());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void concurrentRevocation(String engine) throws Exception {
        try (var db = setup(engine)) {
            attach();
            assertFalse(ordered(aggregate(), () -> {
                f.protect("default","condition");
                return null;
            }, () -> { f.signIn("reader"); return firstCommit(); }));
            assertEquals(0, decisions());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void effectiveAuthorityAndAmbiguousGrant(String engine) throws Exception {
        try (var db = setup(engine)) {
            f.protect("one","create");
            f.signIn("reader");
            assertThrows(UnauthorisedAccessException.class, () -> f.coordinator.run(request("test", basis, false),
                    () -> w.repository.storeResource(w.item("child"), false)));
            f.signIn("admin");
            assertThrows(InvalidBasis.class, () -> f.coordinator.run(request("test", basis, false), () -> {
                w.repository.deleteResource(ScopeGraphTest.RBAC, "RoleBinding", "one", "root");
                return w.repository.storeResource(w.item("child"));
            }));
            assertEquals(1, db.jdbc.queryForObject("select count(*) from resources where kind='rolebinding'", Integer.class));
            assertTrue(w.committedMembers().isEmpty());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void noRenewalOnRetry(String engine) throws Exception {
        try (var db = setup(engine)) {
            var shortLived = new BasisService(f.coordinator, new ScopeStore(db.jdbc), f.authority, f.graph, f.limits,
                    new BasisRecords(db.jdbc, f.limits, "service", "tenant", Duration.ofMillis(500)));
            var shortBasis = shortLived.acquire(Set.of(f.a));
            var attempts = new AtomicInteger();
            assertThrows(InvalidBasis.class, () -> commits.execute(request("retry", shortBasis, false), input, () -> {
                attempts.incrementAndGet();
                w.service.create(w.item("decision"));
                while (Instant.now().isBefore(shortBasis.expiresAt())) Thread.sleep(1);
                throw new SQLException("retry", "40001");
            }));
            assertEquals(1, attempts.get());
            assertEquals(0, decisions());
            assertEquals(0, w.publications());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void requestedBeforeWork(String engine) throws Exception {
        try (var db = setup(engine)) {
            attach();
            assertThrows(InvalidBasis.class, () -> f.coordinator.run(request("omit", null, false), () -> fail()));
            assertThrows(InvalidBasis.class, () -> f.coordinator.run(aggregate(), () ->
                    w.writer.internal("approve", API, KIND, "one", "decision",
                            () -> w.repository.storeResource(w.item("child")))));
            assertTrue(w.committedMembers().isEmpty());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void implicitNamespace(String engine) throws Exception {
        try (var db = setup(engine)) {
            attach();
            commits.execute(request("batch", basis, false), input, () -> {
                w.service.insertOrUpdate(List.of(w.item("decision"), w.item("other")), false, EMPTY);
                return null;
            });
            assertTrue(w.namespaceExists());
            assertEquals(2, w.committedMembers().size());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void voluntaryDefinitionEditChecksOriginalVector(String engine) throws Exception {
        try (var db = setup(engine)) {
            var before = compiled(f.a, f.catalog.definition(w.state().instance()), false);
            var after = compiled(f.a, f.select("one"), false);
            var edit = new Request("edit", "update", f.a, Optional.of(basis.token()), false);
            f.coordinator.run(edit, () -> {
                f.catalog.apply(new Change("update", Optional.of(before), Optional.of(after)));
                assertEquals(basis.entries().getFirst(), w.state());
                return null;
            });
            assertNotEquals(basis.entries().getFirst().definition(), w.state().definition());
            assertFalse(firstCommit());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void decisionBeforeBinding(String engine) throws Exception {
        try (var db = setup(engine)) {
            assertTrue(ordered(request("decision", null, false), () -> {
                w.repository.storeResource(w.item("decision"));
                return null;
            }, () -> { attach(); return true; }));
            assertEquals(1, decisions());
            assertThrows(InvalidBasis.class, () -> w.repository.deleteResource(API, KIND, "one", "decision"));
            assertEquals(1, decisions());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void decisionBeforeRevocation(String engine) throws Exception {
        try (var db = setup(engine)) {
            attach();
            assertTrue(ordered(request("decision", basis, false), () -> {
                w.repository.storeResource(w.item("decision"));
                return null;
            }, () -> {
                f.run(() -> { f.protect("default", "condition"); return null; });
                return true;
            }));
            assertEquals(1, decisions());
            f.signIn("reader");
            var current = bases.acquire(Set.of(f.a));
            assertThrows(InvalidBasis.class, () -> f.coordinator.run(request("next", current, false), () -> fail()));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void grantEditAndProtectedUse(String engine) throws Exception {
        try (var db = setup(engine)) {
            f.define(f.b, f.ref(f.b, f.a));
            var key = new Address(new TypeKey(API, "ResourceScopeBinding"), "one", "share");
            var grant = binding(key, new ScopeGrant(f.a, f.b));
            assertThrows(InvalidBasis.class, () -> f.coordinator.run(request("id", basis, false), () -> {
                f.catalog.apply(new Change("create", Optional.empty(), Optional.of(grant)));
                return w.repository.storeResource(w.item("decision"));
            }));
            assertTrue(db.jdbc.queryForList("select 1 from scope_grant").isEmpty());
            assertEquals(0, decisions());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void replayAfterBasisCleanup(String engine) throws Exception {
        try (var db = setup(engine)) {
            var request = request("id", basis, false);
            var result = commits.execute(request, input, () -> {
                w.repository.storeResource(w.item("decision"));
                return null;
            });
            db.jdbc.update("delete from scope_basis");
            assertEquals(result, commits.execute(request, input, () -> fail()));
            f.signIn("reader");
            assertThrows(InvalidBasis.class, () -> commits.execute(request, input, () -> fail()));
            assertEquals(1, decisions());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void externalMembershipRecheckedBeforeCommit(String engine) throws Exception {
        try (var db = setup(engine)) {
            f.protect("one");
            db.jdbc.update("update resources set spec=? where kind='rolebinding'", f.mapper.writeValueAsBytes(
                    Map.of("subjects", List.of(Map.of("kind","Group","name","writers","apiGroup","rbac.chthonios.org")),
                    "roleRef", Map.of("kind","Role","name","root","apiGroup","rbac.chthonios.org"))));
            var memberships = new HashSet<>(Set.of("writers"));
            var groups = new org.chthonios.core.auth.GroupLookup(null, null) {
                @Override public Set<String> freshGroups(org.chthonios.core.model.auth.AuthenticationDetails caller) {
                    return Set.copyOf(memberships);
                }
            };
            ReflectionTestUtils.setField(f.authenticator, "groups", groups);
            assertThrows(UnauthorisedAccessException.class, () -> f.coordinator.run(request("change", null, false), () -> {
                w.repository.storeResource(w.item("decision"));
                memberships.clear();
                return null;
            }));
            assertTrue(memberships.isEmpty());
            assertEquals(0, decisions());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void tokenlessDeclarationCannotGrantItselfAuthority(String engine) throws Exception {
        try (var db = setup(engine)) {
            f.protect("default", "selectAcrossNamespaces");
            f.signIn("reader");
            var global = new Address(SCOPE, "", "crossing");
            var declaration = compiled(global, f.select("one"), true);
            assertThrows(UnauthorisedAccessException.class, () -> f.apply(null, declaration));
            var grant = new tools.jackson.dataformat.yaml.YAMLMapper().readValue("""
                    apiVersion: rbac.chthonios.org/v1
                    kind: RoleBinding
                    metadata: {name: self}
                    spec:
                      subjects: [{kind: User, name: reader, apiGroup: rbac.chthonios.org}]
                      roleRef: {kind: Role, name: root, apiGroup: rbac.chthonios.org}
                    """, org.chthonios.iac.model.rbac.RoleBinding.class);
            assertThrows(UnauthorisedAccessException.class, () -> f.coordinator.run(aggregate(), () -> {
                w.repository.storeResource(grant);
                f.catalog.apply(new Change("create", Optional.empty(), Optional.of(declaration)));
                return null;
            }));
            assertTrue(db.jdbc.queryForList("select 1 from resources where name='self'").isEmpty());
            assertTrue(db.jdbc.queryForList("select 1 from scope_instance where name='crossing'").isEmpty());
            assertTrue(db.jdbc.queryForList("select 1 from scope_admin_audit where name='crossing'").isEmpty());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void competingReceiptBetweenAttempts(String engine) throws Exception {
        try (var db = setup(engine); var worker = Executors.newSingleThreadExecutor()) {
            attach();
            var request = request("shared", basis, false);
            var winner = new CompletableFuture<Optional<ConditionalCommit.Receipt>>();
            var attempts = new AtomicInteger();
            var receipt = commits.execute(request, input, () -> {
                assertEquals(1, attempts.incrementAndGet());
                w.service.create(w.item("decision"));
                // Let the identical caller commit on a second connection after
                // rollback releases the fence but before the retry loop resumes.
                org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                        new org.springframework.transaction.support.TransactionSynchronization() {
                            @Override public void afterCompletion(int status) {
                                worker.execute(() -> {
                                    try {
                                        f.signIn("admin");
                                        winner.complete(commits.execute(request, input, () -> {
                                            w.service.create(w.item("decision"));
                                            return null;
                                        }));
                                    } catch (Throwable failure) {
                                        winner.completeExceptionally(failure);
                                    }
                                });
                                winner.orTimeout(15, TimeUnit.SECONDS).join();
                            }
                        });
                throw new SQLException("retry", "40001");
            });
            assertEquals(winner.get(), receipt);
            assertTrue(receipt.isPresent());
            assertEquals(1, decisions());
            assertEquals(1, w.publications());
            assertEquals(1, db.jdbc.queryForObject("select count(*) from scope_receipt", Integer.class));
        }
    }
}
