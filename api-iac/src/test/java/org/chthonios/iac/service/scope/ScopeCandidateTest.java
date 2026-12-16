package org.chthonios.iac.service.scope;

import java.util.*;
import org.chthonios.iac.bus.ResourceOutputTransformerRoutes;
import org.chthonios.iac.model.core.*;
import org.chthonios.iac.service.*;
import org.chthonios.iac.service.repository.DatabaseResourceRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.test.util.ReflectionTestUtils;
import static org.chthonios.iac.service.scope.ScopeGraphTest.CLAIM;
import static org.chthonios.iac.service.scope.ScopeDefinition.*;
import static org.chthonios.iac.service.scope.ScopePredicate.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ScopeCandidateTest {
    static List<String> engines() { return ScopeDatabase.engines(); }
    final ScopeGraphTest f = new ScopeGraphTest();
    @AfterEach void clear() { f.clear(); }

    Image image(String body) {
        return new Image("id", new Address(CLAIM, "one", "claim"), f.mapper.readTree(body), Map.of());
    }

    ScopeDefinition select(ScopePredicate... predicates) {
        return new ScopeDefinition(new Select(List.of(new Rule(CLAIM, List.of("one"), List.of(predicates)))), List.of());
    }

    Change create(Image image) { return new Change("create", Optional.empty(), Optional.of(image)); }

    @ParameterizedTest @MethodSource("engines")
    void removedLabel(String engine) throws Exception {
        try (var db = f.setup(engine)) {
            var index = new CandidateIndex(db.jdbc, f.limits, f.catalog);
            var ledger = f.define(f.a, select(new ScopePredicate(Source.LABEL, "team", Scalar.STRING,
                    Operator.EQUALS, List.of(f.mapper.valueToTree("ledger"))))).instance();
            f.activate(f.catalog.stamp(f.a));
            var before = image("{\"metadata\":{\"labels\":{\"team\":\"ledger\"}}}");
            var removeLabel = new Change("update", Optional.of(before), Optional.of(image("{}")));
            var billingChange = create(image("{\"metadata\":{\"labels\":{\"team\":\"billing\"}}}"));
            assertTrue(index.lookup(removeLabel).contains(ledger));
            assertFalse(index.lookup(billingChange).contains(ledger));
            f.define(f.a, select(new ScopePredicate(Source.ANNOTATION, "x", Scalar.STRING,
                    Operator.DOES_NOT_EXIST, List.of())));
            f.activate(f.catalog.stamp(f.a));
            assertEquals(Set.of(ledger), index.lookup(billingChange));
            assertTrue(index.lookup(create(image("{\"metadata\":{\"annotations\":{\"x\":null}}}"))).isEmpty());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void narrowed(String engine) throws Exception {
        try (var db = f.setup(engine)) {
            var stamp = f.define(f.a, new ScopeDefinition(f.select("one").operation(),
                    List.of(new Sensitivity(CLAIM, List.of(List.of("spec", "a.b")), List.of()))));
            var triples = new ScopeSensitivity(f.catalog.definition(stamp.instance()));
            var defaults = new ScopeSensitivity(f.select("one"));
            var before = image("{\"spec\":{\"a.b\":null}}");
            var scoreOnly = image("{\"spec\":{\"a.b\":null,\"score\":2}}");
            var sameRevisionEdit = image("{}");
            assertFalse(triples.changed(before, scoreOnly));
            assertTrue(defaults.changed(before, sameRevisionEdit));
            assertTrue(triples.changed(before, sameRevisionEdit));
            assertTrue(defaults.changed(before, before));
            var indexes = new ScopeSensitivity(new ScopeDefinition(f.select("one").operation(),
                    List.of(new Sensitivity(CLAIM, List.of(), List.of("price")))));
            var indexed = new Image(before.id(), before.address(), before.body(), Map.of("price", f.mapper.readTree("null")));
            var priced = new Image(before.id(), before.address(), before.body(), Map.of("price", f.mapper.readTree("1")));
            assertTrue(indexes.changed(indexed, priced));
            assertThrows(IllegalArgumentException.class, () -> indexes.changed(before, priced));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void unsafeIndex(String engine) throws Exception {
        try (var db = f.setup(engine)) {
            var routes = mock(ResourceOutputTransformerRoutes.class);
            var registry = mock(ResourceRegistry.class);
            var cache = mock(ResourceLocalCache.class);
            when(registry.getResourceLocalCache()).thenReturn(cache);
            var policy = new ResourceIndexPolicy();
            policy.setSpec(new ResourceIndexPolicySpec(List.of(
                    new ResourceIndexPolicySpecItem("ok","s0",new ExpressionSpec("groovy","safe")),
                    new ResourceIndexPolicySpecItem("bad","s1",new ExpressionSpec("groovy","unsafe")))));
            var resource = new ResourceIndexPolicy();
            resource.setMetadata(new GlobalMetadata("sample"));
            resource.setApiVersion("iac.chthonios.org/v1");
            resource.setKind("ResourceIndexPolicy");
            when(cache.getResourceIndexPolicy(resource.getApiVersion(), resource.getKind())).thenReturn(policy);
            var repository = new DatabaseResourceRepository(f.mapper, registry, null, routes, 10) {};
            var trust = new IndexTrust();
            trust.setApprovedProducers(Set.of(new IndexTrust.Approval("groovy", "safe", IndexTrust.VERSION)));
            ReflectionTestUtils.setField(repository, "indexTrust", trust);
            assertThrows(IllegalArgumentException.class, () -> f.run(() -> repository.indexResource(resource, "create")));
            verifyNoInteractions(routes);
            repository.indexResource(resource, "create");
            verify(routes).transform("groovy(unsafe)", resource, "create");
            policy.getSpec().setItems(policy.getSpec().getItems().subList(0, 1));
            trust.requireApproved(policy);
            trust.setApprovedProducers(Set.of(new IndexTrust.Approval("groovy", "safe", "obsolete")));
            assertThrows(IllegalArgumentException.class, () -> trust.requireApproved(policy));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void boundedAndInverse(String engine) throws Exception {
        try (var db = f.setup(engine)) {
            var index = new CandidateIndex(db.jdbc, f.limits, f.catalog);
            var broad = f.define(f.a, f.select("one"));
            var other = new Address(f.a.type(), "one", "other");
            f.activate(broad);
            f.limits.setBucket(1);
            assertThrows(IllegalArgumentException.class, () -> f.define(other, f.select("one")));
            var only = f.define(other, select(new ScopePredicate(Source.LABEL, "x", Scalar.STRING,
                    Operator.NOT_EQUALS, List.of(f.mapper.valueToTree("no")))));
            assertEquals(Set.of(broad.instance()), index.lookup(create(image("{}"))));
            f.activate(only);
            db.jdbc.update("insert into scope_member values(?,?)", f.catalog.stamp(other).generation(), "id");
            assertEquals(Set.of(only.instance(), broad.instance()), index.lookup(create(image("{}"))));
            f.limits.setWork(1);
            assertThrows(CandidateIndex.Overflow.class, () -> index.lookup(create(image("{}"))));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void producerChange(String engine) throws Exception {
        try (var db = f.setup(engine)) {
            var index = new CandidateIndex(db.jdbc, f.limits, f.catalog);
            var stamp = f.define(f.a, select(new ScopePredicate(Source.INDEX, "price", Scalar.NUMBER,
                    Operator.GREATER_THAN, List.of(f.mapper.valueToTree(2)))));
            var dependent = f.define(new Address(f.a.type(), "one", "child"), f.ref(f.a, f.a));
            f.activate(stamp);
            assertThrows(IllegalArgumentException.class, () -> index.lookup(create(image("{}"))));
            var sample = image("{}");
            for (int price : List.of(1,3)) {
                var indexed = new Image(sample.id(), sample.address(), sample.body(), Map.of("price", f.mapper.valueToTree(price)));
                assertEquals(price > 2, index.lookup(create(indexed)).contains(stamp.instance()));
            }
            f.activate(dependent);
            var policy = new Address(new TypeKey("iac.chthonios.org/v1","ResourceIndexPolicy"), "", "test-org-v1-Claim");
            f.run(() -> {
                f.catalog.apply(create(new Image("policy", policy, f.mapper.readTree("{}"), Map.of())));
                return null;
            });
            assertNull(f.catalog.stamp(f.a).generation());
            assertNull(f.catalog.stamp(dependent.instance()).generation());
            f.activate(stamp);
            db.jdbc.update("update scope_runtime set producer_version='obsolete'");
            f.catalog.checkProducers();
            assertNull(f.catalog.stamp(f.a).generation());
            f.activate(stamp);
            f.catalog.checkProducers();
            assertNotNull(f.catalog.stamp(f.a).generation());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void equalityRejectsWrongScalarBeforeLookup(String engine) throws Exception {
        try (var db = f.setup(engine)) {
            var index = new CandidateIndex(db.jdbc, f.limits, f.catalog);
            f.define(f.a, select(new ScopePredicate(Source.INDEX, "price", Scalar.NUMBER,
                    Operator.EQUALS, List.of(f.mapper.valueToTree(2)))));
            var sample = image("{}");
            f.activate(f.catalog.stamp(f.a));
            var wrong = new Image(sample.id(), sample.address(), sample.body(), Map.of("price", f.mapper.valueToTree("2")));
            assertThrows(IllegalArgumentException.class, () -> index.lookup(create(wrong)));
            var absent = new Image(sample.id(), sample.address(), sample.body(), Map.of("price", f.mapper.readTree("null")));
            assertTrue(index.lookup(create(absent)).isEmpty());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void rejectsOldWriterBeforeWork(String engine) throws Exception {
        try (var db = f.setup(engine)) {
            f.catalog.checkProducers();
            var stamp = f.define(f.a, select(new ScopePredicate(Source.INDEX, "price", Scalar.NUMBER,
                    Operator.EQUALS, List.of(f.mapper.valueToTree(2)))));
            f.activate(stamp);
            var trust = new IndexTrust();
            trust.setApprovedProducers(Set.of(new IndexTrust.Approval("groovy", "safe", IndexTrust.VERSION)));
            ReflectionTestUtils.setField(f.catalog, "trust", trust);
            f.catalog.checkProducers();
            assertNull(f.catalog.stamp(f.a).generation());
            f.activate(stamp);
            assertThrows(IllegalStateException.class, () -> f.run(() -> fail("stale writer reached work")));
            var next = new ScopeCoordinator(new org.chthonios.iac.conf.ScopeConfiguration()
                    .scopeTransaction(db.jdbc.getDataSource()), new ScopeStore(db.jdbc), 3, new ScopeFences(db.jdbc, db.readiness), trust);
            var request = new Request("next", "update", f.a, Optional.empty(), false);
            assertNotNull(next.run(request, () -> f.catalog.stamp(f.a).generation()));
        }
    }
}
