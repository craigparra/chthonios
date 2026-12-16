package org.chthonios.iac.service.scope;

import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import static org.junit.jupiter.api.Assertions.*;
import static org.chthonios.iac.service.scope.ScopeWriterTest.*;
import static org.chthonios.iac.service.scope.ScopeCatalog.*;

class ScopeRaceTest {
    static List<String> engines() { return ScopeDatabase.engines(); }
    private final ScopeWriterTest left = new ScopeWriterTest(), right = new ScopeWriterTest();
    private final ScopeGraphTest f = left.f;
    private final Address decision = new Address(new TypeKey(API,KIND),"one","decision");

    private ScopeDatabase start(String engine) throws Exception {
        var db = left.setup(engine);
        right.connect(db,false);
        f.signIn("admin");
        return db;
    }

    @org.junit.jupiter.api.AfterEach void clear() { left.clear(); right.clear(); }

    // The first writer holds the configuration row. Release it only once
    // the peer has opened its transaction and attempts that exact SQL update.
    static <T> Future<T> waiting(ExecutorService pool, ScopeGraphTest peer, Callable<T> second) throws Exception {
        var attempted = new CountDownLatch(1);
        peer.beforeFence = attempted::countDown;
        try {
            var result = pool.submit(() -> {
                peer.signIn("admin");
                return second.call();
            });
            assertTrue(attempted.await(10,TimeUnit.SECONDS));
            assertThrows(TimeoutException.class, () -> result.get(100,TimeUnit.MILLISECONDS));
            return result;
        } finally { peer.beforeFence = () -> {}; }
    }

    private boolean approve(Basis basis, Callable<Void> staged) throws Exception {
        try {
            return right.commits.execute(new Request("approve","create", decision,Optional.of(basis.token()),false),
                    new byte[]{42}, () -> {
                        right.repository.storeResource(right.item("decision"));
                        return staged.call();
                    }).isPresent();
        } catch (InvalidBasis rejected) { return false; }
    }

    @ParameterizedTest @MethodSource("engines")
    void commitOrder(String engine) throws Exception {
        try (var db = start(engine); var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var before = right.bases.acquire(Set.of(f.a));
            var blocked = f.run(() -> {
                left.repository.storeResource(left.item("counterexample"));
                return waiting(pool, right.f, () -> approve(before, () -> null));
            });
            assertFalse(blocked.get(15,TimeUnit.SECONDS));
            assertEquals(0, db.jdbc.queryForObject("select count(*) from scope_receipt",Integer.class));
            var reconciled = right.bases.acquire(Set.of(f.a));
            var later = new ArrayList<Future<?>>();
            assertTrue(approve(reconciled, () -> {
                later.add(waiting(pool, f, () -> left.repository.storeResource(left.item("later"))));
                return null;
            }));
            later.getFirst().get(15,TimeUnit.SECONDS);
            assertEquals(1, db.jdbc.queryForObject("select count(*) from scope_receipt",Integer.class));
            assertEquals(ScopeAcceptanceTest.fullRecompute(db),left.committedMembers());
            assertEquals(0,left.publications()+right.publications());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void bindingAndStaleCache(String engine) throws Exception {
        try (var db = start(engine); var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            assertTrue(right.cache.getRoleBindingsKindXRefMap().isEmpty());
            var before = right.bases.acquire(Set.of(f.a));
            f.activate(f.define(f.b,f.select("two")));
            var gate = new Address(POLICY,"one","gate");
            f.apply(null,policy(gate,new ScopePolicy(List.of(f.b))));
            var any = new PolicyRule.State(PolicyRule.Presence.ANY,List.of());
            var rule = new PolicyRule("*",decision.type(),"one","decision",any,any);
            var blocked = f.run(() -> {
                f.apply(null,policyBinding(new Address(POLICY_BINDING,"one","bind"),
                        new ScopePolicy.Binding(gate,List.of(rule))));
                return waiting(pool, right.f, () -> approve(before,() -> null));
            });
            assertFalse(blocked.get(15,TimeUnit.SECONDS));
            assertEquals(0,db.jdbc.queryForObject("select count(*) from scope_receipt",Integer.class));
            f.run(() -> { f.protect("default"); return null; });
            assertTrue(right.cache.getRoleBindingsKindXRefMap().isEmpty());
            right.f.signIn("reader");
            assertThrows(InvalidBasis.class,() -> right.bases.acquire(Set.of(f.a)));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void decisionBeforeAdmission(String engine) throws Exception {
        try (var db = start(engine); var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var before = right.bases.acquire(Set.of(f.a));
            f.activate(f.define(f.b,f.select("two")));
            var gate = new Address(POLICY,"one","gate");
            f.apply(null,policy(gate,new ScopePolicy(List.of(f.b))));
            var any = new PolicyRule.State(PolicyRule.Presence.ANY,List.of());
            var rule = new PolicyRule("*",decision.type(),"one","decision",any,any);
            var binding = policyBinding(new Address(POLICY_BINDING,"one","bind"),
                    new ScopePolicy.Binding(gate,List.of(rule)));
            var admissions = new ArrayList<Future<Void>>();
            assertTrue(approve(before, () -> {
                admissions.add(waiting(pool,f,() -> { f.apply(null,binding); return null; }));
                return null;
            }));
            admissions.getFirst().get(15,TimeUnit.SECONDS);
            assertEquals(1,db.jdbc.queryForObject("select count(*) from scope_receipt",Integer.class));
            assertThrows(InvalidBasis.class,() -> right.repository.deleteResource(API,KIND,"one","decision"));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void cycle(String engine) throws Exception {
        try (var db = start(engine); var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            f.define(f.b,f.select("two"));
            var edit = f.run(() -> {
                f.define(f.a,f.ref(f.a,f.b));
                return waiting(pool, right.f, () -> right.f.define(f.b,f.ref(f.b,f.a)));
            });
            var failure = assertThrows(ExecutionException.class,() -> edit.get(15,TimeUnit.SECONDS));
            assertTrue(assertInstanceOf(IllegalArgumentException.class,failure.getCause()).getMessage().contains("cycle"));
            assertEquals(1, db.jdbc.queryForObject("select count(*) from scope_dependency", Integer.class));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void randomWrites(String engine) throws Exception {
        try (var db = start(engine)) {
            var random = new Random(4815);
            for (int i=0; i<60; i++) {
                var writer = random.nextBoolean() ? left : right;
                var name = "item-" + random.nextInt(12);
                var addresses = db.jdbc.queryForList("select namespace from resources where name=?", String.class, name);
                if (addresses.isEmpty()) writer.repository.storeResource(writer.item(name));
                else {
                    var ns = addresses.getFirst();
                    switch (random.nextInt(3)) {
                        case 0 -> writer.repository.deleteResource(API,KIND,ns,name);
                        case 1 -> writer.repository.moveResource(API,ns,KIND,name,ns.equals("one")?"two":"one",name);
                        default -> {
                            var item = writer.item(name);
                            item.getMetadata().setNamespace(ns);
                            item.setSpec(Map.of("value",i));
                            writer.repository.storeResource(item,false);
                        }
                    }
                }
                assertEquals(ScopeAcceptanceTest.fullRecompute(db),left.committedMembers(),"step "+i);
            }
            assertEquals(0,left.publications()+right.publications());
        }
    }
}
