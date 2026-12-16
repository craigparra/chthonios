package org.chthonios.iac.service.scope;

import java.util.*;
import java.util.function.Function;
import org.apache.camel.impl.DefaultCamelContext;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.iac.bus.ResourceOutputTransformerRoutes;
import org.chthonios.iac.model.core.*;
import org.chthonios.iac.service.ResourceLocalCache;
import org.chthonios.iac.service.repository.DatabaseResourceRepository;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;
import static org.chthonios.iac.service.scope.ScopeCatalog.*;
import static org.chthonios.iac.service.scope.ScopeDefinition.*;
import static org.chthonios.iac.service.scope.ScopeGraphTest.CLAIM;
import static org.chthonios.iac.service.scope.ScopeContract.Outcome.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.chthonios.core.bus.Headers.*;

/** Same histories and assertions for any client of this disposable IAC instance.
 * Administrative setup and independent database checks stay outside the client. */
final class ScopeContract implements AutoCloseable {
    interface Client {
        Basis obtain(Set<Address> scopes) throws Exception;
        ScopePage page(String token, Address scope, Optional<String> cursor, int limit) throws Exception;
        Optional<ConditionalCommit.Receipt> use(Request request, Resource input) throws Exception;
    }

    // A transport test can bind its adapter to these exact services and resources.
    record Services(BasisService bases, ScopePages pages, ConditionalCommit commits, ScopeGraphTest fixture)
            implements Client {
        public Basis obtain(Set<Address> scopes) throws Exception {
            return bases.acquire(scopes);
        }
        public ScopePage page(String token, Address scope, Optional<String> cursor, int limit) throws Exception {
            return pages.read(token, scope, cursor, limit);
        }
        public Optional<ConditionalCommit.Receipt> use(Request request, Resource input) throws Exception {
            return commits.execute(request, fixture.mapper.writeValueAsBytes(input), () -> {
                fixture.repository.storeResource(input);
                return null;
            });
        }
    }

    enum Outcome { COMMITTED, STALE, PREVIEW, DENIED, RESTART, UNCHANGED }

    private final ScopePageTest fixture = new ScopePageTest();
    private final ScopeGraphTest f = fixture.f;
    private final Address ledger = f.a, restricted = f.b;
    private final Address target = new Address(CLAIM, "one", "decision");
    private final ScopeDatabase db;
    private final ScopeRebuild rebuild;
    private final GenerationActivation activation;
    private final Client client;
    private final IndexTrust trust;
    private JsonNode expected;

    ScopeContract(String engine) throws Exception { this(engine, services -> services); }

    ScopeContract(String engine, Function<Services, Client> adapter) throws Exception {
        db = f.setup(engine);
        try {
            fixture.setup();
            f.signIn("admin");
            var maintenance = new ScopeMaintenance(db.jdbc, f.limits, f.catalog, f.graph,
                    new CandidateIndex(db.jdbc, f.limits, f.catalog));
            var commits = new ConditionalCommit(f.catalog, fixture.service);
            var writer = new RepositoryParticipation(f.coordinator, f.catalog, maintenance, f.authority, db.jdbc,
                    fixture.context.getBean(ResourceLocalCache.class), commits);
            fixture.context.getBeanFactory().registerSingleton("writer", writer);
            ReflectionTestUtils.setField(f.repository, "participation",
                    fixture.context.getBeanProvider(RepositoryParticipation.class));
            trust = (IndexTrust) ReflectionTestUtils.getField(f.coordinator, "trust");
            rebuild = new ScopeRebuild(db.jdbc, f.coordinator, f.graph, f.catalog, f.authority, f.limits,
                    maintenance, writer, (DatabaseResourceRepository) f.repository, trust);
            activation = new GenerationActivation(rebuild, db.jdbc, f.catalog, f.graph, f.limits);
            client = adapter.apply(new Services(fixture.service, fixture.pages, commits, f));
        } catch (Exception | Error failure) {
            close();
            throw failure;
        }
    }

    @Override public void close() {
        try { fixture.clear(); } finally { db.close(); }
    }

    void run(String scenario) throws Exception {
        try (var file = ScopeContract.class.getResourceAsStream("/scope/contract/scenarios.yaml")) {
            expected = new YAMLMapper().readTree(Objects.requireNonNull(file)).required(scenario);
        }
        switch (scenario) {
            case "ledgerRace" -> ledgerRace();
            case "privacy" -> privacy();
            case "reference" -> reference();
            case "recovery" -> recovery();
            case "permissions" -> permissions();
            case "retry" -> retry();
            default -> throw new IllegalArgumentException(scenario);
        }
    }

    private void check(String key, Object actual) {
        assertEquals(expected.required(key), f.mapper.valueToTree(actual), key);
    }

    private Resource claim(String namespace, String name, Map<String,String> labels, String subject, String text) {
        var metadata = new ResourceMetadata(name, namespace, new HashMap<>(labels), new HashMap<>());
        var resource = new Resource(CLAIM.apiVersion(), CLAIM.kind(), metadata, Map.of("subject", subject, "text", text));
        Resource.Annotations.add(resource, Resource.Annotations.REVISION, 7);
        return resource;
    }

    // Coordinated repository writes with publication entirely disabled.
    private void put(String namespace, String name) throws Exception {
        f.repository.storeResource(claim(namespace, name, Map.of(), name, name));
    }

    private Basis obtain(Address... scopes) throws Exception {
        var basis = client.obtain(Set.of(scopes));
        assertEquals(Set.of(scopes), Set.copyOf(basis.entries().stream().map(Stamp::scope).toList()));
        assertEquals(scopes.length, basis.entries().size());
        assertTrue(basis.token() != null && !basis.token().isBlank());
        return basis;
    }

    private ScopePage first(Basis basis, Address scope) throws Exception {
        return client.page(basis.token(), scope, Optional.empty(), 1);
    }

    private ScopePage next(Basis basis, Optional<String> cursor) throws Exception {
        assertTrue(cursor.isPresent());
        return client.page(basis.token(), ledger, cursor, 1);
    }

    private void protect(Address... required) throws Exception {
        var policy = new Address(POLICY, "one", "gate");
        var binding = new Address(POLICY_BINDING, "one", "attach");
        var any = new PolicyRule.State(PolicyRule.Presence.ANY, List.of());
        f.apply(null, policy(policy, new ScopePolicy(List.of(required))));
        f.apply(null, policyBinding(binding, new ScopePolicy.Binding(policy, List.of(
                new PolicyRule("*", CLAIM, "one", "decision", any, any)))));
    }

    private record Result(Outcome outcome, Optional<ConditionalCommit.Receipt> receipt) {}

    private Result use(Basis basis, String id, String input, boolean preview) throws Exception {
        var request = new Request(id, "create", target, Optional.of(basis.token()), preview);
        try {
            var receipt = client.use(request, claim("one", "decision", Map.of(), "orders", input));
            assertEquals(!preview, receipt.isPresent());
            receipt.ifPresent(r -> assertEquals(id, r.operationId()));
            return new Result(preview ? PREVIEW : COMMITTED, receipt);
        } catch (InvalidBasis stale) {
            return new Result(STALE, Optional.empty());
        } catch (UnauthorisedAccessException denied) {
            return new Result(DENIED, Optional.empty());
        }
    }

    private Outcome commit(Basis basis) throws Exception {
        return use(basis, "approve", "orders-42", false).outcome();
    }

    private int decisions() {
        return db.jdbc.queryForObject("select count(*) from resources where kind='claim' and name='decision'", Integer.class);
    }

    private void ledgerRace() throws Exception {
        protect(ledger);
        put("one", "orders");
        put("one", "evidence");
        var basis = obtain(ledger);
        var cursor = first(basis, ledger).cursor();
        put("one", "counterexample");
        var droppedCounterexample = commit(basis);
        assertEquals(STALE, droppedCounterexample);
        check("droppedCounterexample", droppedCounterexample);
        assertEquals(0, decisions());
        assertThrows(RestartTraversal.class, () -> next(basis, cursor));
        check("continuation", RESTART);
        var reconciled = obtain(ledger);
        assertNotEquals(basis.entries(), reconciled.entries());
        put("billing", "invoice");
        var billingOnly = commit(reconciled);
        assertEquals(COMMITTED, billingOnly);
        check("billingOnly", billingOnly);
        check("decisionCount", decisions());
    }

    private record PageView(List<MemberView> members, ScopePage.Coverage coverage, boolean more) {
        PageView(ScopePage page) { this(page.members(), page.coverage(), page.cursor().isPresent()); }
    }
    private record Transcript(List<Stamp> identifiers, List<PageView> pages, String observationError,
                              String pageError, Result condition) {}
    private record History(Transcript publicTranscript, List<MemberView> reviewerView) {}

    private History history(Basis visible, Optional<String> cursor) throws Exception {
        f.signIn("reader");
        var fresh = obtain(ledger);
        var pages = List.of(new PageView(first(fresh, ledger)), new PageView(next(visible, cursor)));
        assertTrue(pages.getFirst().more());
        assertFalse(pages.getLast().more());
        assertEquals(2, pages.stream().flatMap(p -> p.members().stream()).map(MemberView::address).distinct().count());
        var denied = assertThrows(InvalidBasis.class, () -> obtain(restricted));
        var missing = assertThrows(InvalidBasis.class, () -> obtain(new Address(SCOPE, "two", "absent")));
        assertEquals(missing.getMessage(), denied.getMessage());
        var page = assertThrows(RestartTraversal.class, () -> first(visible, restricted));
        var pending = use(visible, "public", "orders-42", false);
        assertEquals(STALE, pending.outcome());
        check("privateObservation", DENIED);
        check("publicPages", pages.size());
        assertEquals(0, decisions());
        f.signIn("admin");
        var review = first(obtain(ledger, restricted), restricted);
        assertTrue(review.cursor().isEmpty());
        return new History(new Transcript(fresh.entries(), pages, denied.getMessage(), page.getMessage(), pending),
                review.members());
    }

    private void privacy() throws Exception {
        protect(ledger, restricted);
        put("one", "orders");
        put("one", "evidence");
        f.protect("two");
        f.signIn("reader");
        var visible = obtain(ledger);
        var cursor = first(visible, ledger).cursor();
        var withoutObjection = history(visible, cursor);
        put("two", "objection");
        var withObjection = history(visible, cursor);
        assertEquals(withoutObjection.publicTranscript(), withObjection.publicTranscript());
        var firstReviewerView = withoutObjection.reviewerView();
        var secondReviewerView = withObjection.reviewerView();
        assertNotEquals(firstReviewerView, secondReviewerView);
        check("reviewerCounts", List.of(firstReviewerView.size(), secondReviewerView.size()));
        assertEquals("objection", secondReviewerView.getFirst().address().name());
        // Both visible-only attempts failed even when the reviewer saw nothing.
        // A consumer can present routine review as pending in both histories.
        check("routineReview", List.of(withoutObjection.publicTranscript().condition().outcome(),
                withObjection.publicTranscript().condition().outcome()));
    }

    private void permissions() throws Exception {
        put("one", "orders");
        put("one", "evidence");
        f.signIn("reviewer");
        var before = obtain(ledger);
        var cursor = first(before, ledger).cursor();
        f.run(() -> { fixture.grant("observe,enumerate", "'*'", "'*'", true); return null; });
        assertThrows(RestartTraversal.class, () -> next(before, cursor));
        check("continuation", RESTART);
        var after = obtain(ledger);
        assertEquals(before.entries(), after.entries());
        check("collection", UNCHANGED);
        check("revokedUse", commit(before));
        assertEquals(0, decisions());
    }

    private void retry() throws Exception {
        protect(ledger);
        f.signIn("reader");
        var before = obtain(ledger);
        check("preview", use(before, "approve", "orders-42", true).outcome());
        check("afterPreview", decisions());
        assertEquals(before.entries(), obtain(ledger).entries());
        var committed = use(before, "approve", "orders-42", false);
        check("first", committed.outcome());
        var afterCommit = obtain(ledger);
        assertNotEquals(before.entries(), afterCommit.entries());
        var replay = use(before, "approve", "orders-42", false);
        check("exact", replay.outcome());
        assertEquals(committed.receipt(), replay.receipt());
        assertEquals(afterCommit.entries(), obtain(ledger).entries());
        check("changedInput", use(before, "approve", "orders-43", false).outcome());
        f.protect("default", "create");
        check("revokedReplay", commit(before));
        check("decisionCount", decisions());
        assertEquals(1, db.jdbc.queryForObject("select count(*) from scope_receipt", Integer.class));
    }

    private void finish(UUID generation) throws Exception {
        for (int step = 0; step < 32; step++) {
            rebuild.catchUp(generation);
            if (activation.activate(generation)) return;
        }
        fail("Incomplete generation");
    }

    private void recovery() throws Exception {
        put("one", "orders");
        var before = obtain(ledger);
        var id = before.entries().getFirst().instance();
        f.run(() -> { new ScopeStore(db.jdbc).invalidate(id); return null; });
        var building = rebuild.start(id);
        assertThrows(InvalidBasis.class, () -> obtain(ledger));
        check("building", DENIED);
        assertThrows(RestartTraversal.class, () -> first(before, ledger));
        finish(building);
        check("afterActivation", commit(before));
        var rebuilt = obtain(ledger);
        assertNotEquals(before.entries().getFirst().generation(), rebuilt.entries().getFirst().generation());
        var changed = new ScopeDefinition(f.select("one").operation(), List.of(textOnly()));
        finish(rebuild.start(f.define(ledger, changed).instance()));
        var edited = obtain(ledger);
        assertNotEquals(rebuilt.entries().getFirst().definition(), edited.entries().getFirst().definition());
        check("afterDefinitionEdit", commit(rebuilt));
        f.run(() -> { f.catalog.delete(ledger); return null; });
        finish(rebuild.start(f.define(ledger, changed).instance()));
        var replacement = obtain(ledger);
        assertNotEquals(id, replacement.entries().getFirst().instance());
        check("afterReplacement", commit(edited));
        check("recoveredMembers", first(replacement, ledger).members().stream().map(m -> m.address().name()).toList());
        assertEquals(0, decisions());
    }

    private Sensitivity textOnly() {
        return new Sensitivity(CLAIM, List.of(List.of("spec", "text")), List.of());
    }

    private Rule labelled(String key, String value) {
        return new Rule(CLAIM, List.of("one"), List.of(new ScopePredicate(ScopePredicate.Source.LABEL, key,
                ScopePredicate.Scalar.STRING, ScopePredicate.Operator.EQUALS, List.of(f.mapper.valueToTree(value)))));
    }

    private void index(DefaultCamelContext camel) throws Exception {
        var routes = new ResourceOutputTransformerRoutes();
        ReflectionTestUtils.setField(routes, "id", "synthetic-index");
        ReflectionTestUtils.setField(routes, "uri", "direct:synthetic-index");
        camel.addRoutes(routes);
        camel.start();
        routes.setProducer(camel.createProducerTemplate());
        String expression = "${body.spec[subject]}";
        trust.setApprovedProducers(Set.of(new IndexTrust.Approval("simple", expression, IndexTrust.VERSION)));
        ReflectionTestUtils.setField(f.catalog, "trust", trust);
        ReflectionTestUtils.setField(f.repository, "indexTrust", trust);
        ReflectionTestUtils.setField(f.repository, "resourceOutputTransformerRoutes", routes);
        f.catalog.checkProducers();
        var policy = new ResourceIndexPolicy();
        policy.setApiVersion(SCOPE.apiVersion());
        policy.setKind("ResourceIndexPolicy");
        policy.setMetadata(new GlobalMetadata("test-org-v1-Claim"));
        var spec = new ResourceIndexPolicySpec(List.of(new ResourceIndexPolicySpecItem(
                "subject", "s0", new ExpressionSpec("simple", expression))));
        spec.setApiVersion(CLAIM.apiVersion());
        policy.setSpec(spec);
        f.repository.storeResource(policy);
    }

    private int count(Address scope) throws Exception {
        var page = first(obtain(scope), scope);
        assertTrue(page.cursor().isEmpty());
        return page.members().size();
    }

    private void reference() throws Exception {
        try (var camel = new DefaultCamelContext()) {
            index(camel);
            var selector = new Select(List.of(labelled("team", "ledger")));
            f.activate(f.define(ledger, new ScopeDefinition(selector, List.of(textOnly()))));
            var refutations = new Address(SCOPE, "one", "refutations");
            var statuses = new Address(SCOPE, "one", "statuses");
            for (var scope : List.of(refutations, statuses)) {
                var relation = scope.equals(refutations) ? "refutes" : "status";
                var ref = new Reference(labelled("relation", relation), "subject",
                        ledger, CLAIM, "ONE", new QualifiedName());
                f.activate(f.define(scope, new ScopeDefinition(ref, List.of())));
            }
            var replies = new Address(SCOPE,"one","replies");
            var chain = new Reference(labelled("relation","reply"),"subject",refutations,CLAIM,"one",new QualifiedName());
            f.activate(f.define(replies,new ScopeDefinition(chain,List.of())));
            f.repository.storeResource(claim("one","reply",Map.of("relation","reply"),"counterexample","response"));
            assertEquals(0,count(replies));
            var counts = new ArrayList<Integer>();
            var refutes = Map.of("relation", "refutes");
            var team = Map.of("team", "ledger");
            var ref = claim("One", "counterexample", refutes, "OrderS", "counterexample");
            var persisted = f.repository.storeResource(ref);
            counts.add(count(refutations));
            var initial = obtain(refutations);
            var orders = claim("oNe", "OrdErs", team, "orders", "proposal");
            f.repository.storeResource(orders);
            counts.add(count(refutations));
            assertEquals(STALE, commit(initial));
            assertEquals(1,count(replies));
            var chainStamp = obtain(replies).entries().getFirst();
            f.run(() -> { new ScopeStore(db.jdbc).invalidate(chainStamp.instance()); return null; });
            var routes = (ResourceOutputTransformerRoutes) ReflectionTestUtils.getField(f.repository,"resourceOutputTransformerRoutes");
            var producer = routes.getProducer();
            routes.setProducer(null);
            try {
                var failed = rebuild.start(chainStamp.instance());
                assertThrows(org.chthonios.iac.lang.ResourceIndexingException.class,() -> finish(failed));
                assertEquals("Failed",rebuild.state(chainStamp.instance()));
                assertThrows(InvalidBasis.class,() -> obtain(replies));
            } finally { routes.setProducer(producer); }
            finish(rebuild.start(chainStamp.instance()));
            assertEquals(1,count(replies));
            assertNotEquals(chainStamp.generation(),obtain(replies).entries().getFirst().generation());
            var unchanged = first(obtain(refutations), refutations).members().getFirst();
            assertEquals("counterexample", unchanged.address().name());
            assertEquals("7", unchanged.revision());
            assertEquals(f.mapper.valueToTree(persisted), unchanged.body());
            var old = obtain(ledger, refutations, statuses);
            var joinedBeforeStatus = obtain(refutations);
            f.repository.storeResource(claim("one", "status", Map.of("relation", "status"), "orders", "obsolete"));
            assertEquals(joinedBeforeStatus.entries(), obtain(refutations).entries());
            check("newStatus", commit(old));
            assertEquals(1, count(statuses));
            var tracked = obtain(ledger);
            f.repository.storeResource(claim("one", "orders", team, "updated", "proposal"), false);
            assertEquals(tracked.entries(), obtain(ledger).entries());
            check("untrackedEdit", UNCHANGED);
            f.repository.storeResource(claim("one", "orders", team, "updated", "new proposal"), false);
            check("trackedEdit", commit(tracked));
            var joined = obtain(refutations);
            f.repository.storeResource(claim("one", "counterexample", refutes, "billing", "counterexample"), false);
            counts.add(count(refutations));
            assertEquals(STALE, commit(joined));
            f.repository.storeResource(ref, false);
            counts.add(count(refutations));
            f.repository.storeResource(claim("one", "orders", Map.of(), "orders", "proposal"), false);
            counts.add(count(refutations));
            f.repository.storeResource(orders, false);
            counts.add(count(refutations));
            f.repository.moveResource(CLAIM.apiVersion(), "one", CLAIM.kind(), "orders", "billing", "orders");
            counts.add(count(refutations));
            assertEquals(0,count(replies));
            check("existingRefutationCounts", counts);
            assertEquals(0, decisions());
        }
    }

    /** A real logical index and deterministic IDs force every dormant source
     * to be encountered before the single matching target. */
    void targetLast(int size) throws Exception {
        try (var camel = new DefaultCamelContext()) {
            index(camel);
            f.limits.setPage(size > 1000 ? 128 : 8);
            var selected = new Select(List.of(labelled("team","ledger")));
            f.activate(f.define(ledger,new ScopeDefinition(selected,List.of())));
            var refutations = new Address(SCOPE,"one","refutations");
            var relation = new Reference(labelled("relation","refutes"),"subject",ledger,CLAIM,"one",new QualifiedName());
            var instance = f.define(refutations,new ScopeDefinition(relation,List.of())).instance();
            f.repository.storeResource(claim("one","orders",Map.of("team","ledger"),"orders","proposal"));
            f.repository.storeResource(claim("one","sample",Map.of("relation","refutes"),"orders","sample"));
            var ids = java.util.stream.IntStream.range(1,size).mapToObj(i -> "ref-"+i).toList();
            db.tx.executeWithoutResult(s -> {
                String old = db.jdbc.queryForObject("select id from resources where name='orders'",String.class);
                db.jdbc.update("update resources set id='zz-target' where id=?",old);
                db.jdbc.update("update scope_member set resource_id='zz-target' where resource_id=?",old);
                db.jdbc.update("update resources set id='ref-0' where name='sample'");
                db.jdbc.batchUpdate("""
                        insert into resources(id,api_version,kind,kind_val,namespace,namespace_val,name,name_val,
                            labels,annotations,spec,revision,s0)
                        select ?,api_version,kind,kind_val,namespace,namespace_val,?,?,labels,annotations,spec,revision,s0
                        from resources where id='ref-0'
                        """,ids,500,(ps,id) -> { for (int i=1;i<=3;i++) ps.setString(i,id); });
            });
            if (size<=1000) f.limits.setCapture(80);
            long start = System.nanoTime();
            var generation = rebuild.start(instance);
            var worker = rebuild;
            int pages = 0;
            boolean captured = false;
            while (true) {
                worker.catchUp(generation);
                assertTrue(++pages < size * 3);
                if (worker.promote(generation)) break;
                assertNull(f.catalog.stamp(refutations).generation());
                if (!captured && db.jdbc.queryForObject("select scanned from scope_checkpoint where generation=?",
                        Boolean.class,generation)) {
                    assertThrows(InvalidBasis.class,() -> obtain(refutations));
                    f.repository.storeResource(claim("one","later",Map.of("relation","refutes"),"orders","late"));
                    captured = true;
                } else if (captured && worker == rebuild) {
                    assertNotNull(db.jdbc.queryForObject("select source_cursor from scope_checkpoint where generation=?",
                            String.class,generation));
                    worker = new ScopeRebuild(db.jdbc,f.coordinator,f.graph,f.catalog,f.authority,f.limits,
                            new ScopeMaintenance(db.jdbc,f.limits,f.catalog,f.graph,new CandidateIndex(db.jdbc,f.limits,f.catalog)),
                            fixture.context.getBean(RepositoryParticipation.class),(DatabaseResourceRepository) f.repository,trust);
                }
            }
            assertTrue(captured);
            assertNotSame(rebuild,worker);
            assertEquals(size+1,db.jdbc.queryForObject("select count(*) from scope_member where generation=?",
                    Integer.class,generation));
            assertEquals(generation,obtain(refutations).entries().getFirst().generation());
            System.out.printf("SCOPE target_last=%d pages=%d elapsed_ms=%d%n",size,pages,(System.nanoTime()-start)/1000000);
            if (size<=1000) {
                // A single later transaction cannot be split during replay.
                // Abandon its shadow and include that exit in a new snapshot.
                f.run(() -> { new ScopeStore(db.jdbc).invalidate(instance); return null; });
                var overflow = rebuild.start(instance);
                f.repository.deleteResource(CLAIM.apiVersion(),CLAIM.kind(),"one","orders");
                for (int i=0;i<size*3 && rebuild.state(instance).equals("Building");i++) {
                    rebuild.catchUp(overflow);
                    assertFalse(rebuild.promote(overflow));
                }
                assertEquals("Failed",rebuild.state(instance));
                assertThrows(InvalidBasis.class,() -> obtain(refutations));
                // Make the failed job due without sleeping and exercise the
                // same automatic re-registration as the recovery timer.
                db.jdbc.update("update scope_instance set check_at=0 where instance=?",instance);
                for (int i=0;i<size*3 && !rebuild.state(instance).equals("Ready");i++) activation.recover();
                assertEquals("Ready",rebuild.state(instance));
                assertEquals(0,count(refutations));
            }
        }
    }

    private void serviceRollback() throws Exception {
        var w = new ScopeWriterTest();
        try {
            w.connect(db,false);
            var scope = new Address(SCOPE,"one","actions");
            var type = new TypeKey(ScopeWriterTest.API,ScopeWriterTest.KIND);
            f.activate(f.define(scope,new ScopeDefinition(new Select(List.of(new Rule(type,List.of("one"),List.of()))),List.of())));
            var transport = new ScopeTransport(w.bases,fixture.pages,w.commits,w.f.authenticator);
            var service = w.service;
            for (String verb : List.of("insert-or-update","patch","transform","indirect")) {
                boolean batch = verb.equals("insert-or-update");
                if (verb.equals("patch")) service.insertOrUpdate(List.of(w.item("a"),w.item("b")),false,ScopeWriterTest.EMPTY);
                int publications = w.publications();
                var before = obtain(scope);
                var headers = new HashMap<>(Map.of(IAC_VERB,batch ? "insert-or-update" : verb,ScopeTransport.BASIS,
                        before.token(),ScopeTransport.ID,"rollback-"+verb));
                if (!batch) headers.putAll(Map.of(IAC_API_VERSION,type.apiVersion(),IAC_KIND,type.kind(),IAC_NAME,"a",IAC_NAMESPACE,"one"));
                assertThrows(java.io.IOException.class, () -> transport.use(headers,"contract",new byte[]{1},() -> {
                    switch (verb) {
                        case "insert-or-update" -> {
                            service.insertOrUpdate(List.of(w.item("a"),w.item("b")),false,ScopeWriterTest.EMPTY);
                            assertTrue(w.namespaceExists());
                        }
                        case "patch" -> service.patch(type.apiVersion(),"one",type.kind(),"a",Map.of("a",42),false);
                        case "transform" -> service.transform(type.apiVersion(),"one",type.kind(),"a",false,ScopeWriterTest.EMPTY);
                        case "indirect" -> service.execute(type.apiVersion(),"one",type.kind(),"a","indirect",null,false);
                    }
                    throw new java.io.IOException("rollback "+verb);
                }));
                assertEquals(before.entries(),obtain(scope).entries());
                assertEquals(publications,w.publications());
                assertEquals(!verb.equals("insert-or-update"),w.namespaceExists());
                assertEquals(verb.equals("insert-or-update") ? 0 : 2,
                        db.jdbc.queryForObject("select count(*) from resources where kind='resource'",Integer.class));
                if (!verb.equals("insert-or-update"))
                    assertEquals(1,f.mapper.valueToTree(w.repository.queryResource(type.apiVersion(),type.kind(),"one","a"))
                            .required("spec").required("a").asInt());
            }
            var before = obtain(scope);
            int publications = w.publications();
            var headers = Map.of(IAC_VERB,"delete-collection",IAC_API_VERSION,type.apiVersion(),IAC_KIND,type.kind(),
                    IAC_NAMESPACE,"one",ScopeTransport.BASIS,before.token(),ScopeTransport.ID,"unsupported");
            assertThrows(IllegalArgumentException.class, () -> transport.use(headers,"contract",new byte[]{1},
                    () -> fail("conditional collection delete is unsupported")));
            w.afterDelete = () -> {
                assertEquals("delete-collection", w.f.coordinator.current().request().verb());
                if (db.jdbc.queryForObject("select count(*) from resources where kind='resource'",Integer.class) == 0)
                    throw new java.io.IOException("rollback bulk delete");
            };
            assertThrows(java.io.IOException.class, () ->
                    service.deleteCollection(type.apiVersion(),"one",type.kind(),ScopeWriterTest.EMPTY,false,0,100));
            assertEquals(2,db.jdbc.queryForObject("select count(*) from resources where kind='resource'",Integer.class));
            assertEquals(before.entries(),obtain(scope).entries());
            assertEquals(publications,w.publications());
            assertEquals(0,db.jdbc.queryForObject("select count(*) from scope_receipt",Integer.class));
        } finally { w.clear(); }
    }

    /** Server histories that also inspect private state or inject failures.
     * Keep these separate from the shared wire examples. */
    enum ServerCase { COMPOSITION, DELEGATION, TOKENS, REPAIR, ROLLBACK, DELIVERY }

    void run(ServerCase scenario) throws Exception {
        switch (scenario) {
            case COMPOSITION -> {
                var team = new Address(SCOPE,"one","team");
                var both = new Address(SCOPE,"one","both");
                var rest = new Address(SCOPE,"one","rest");
                var rule = labelled("team","ledger");
                f.activate(f.define(team,new ScopeDefinition(new Select(List.of(rule,rule)),List.of())));
                f.activate(f.define(both,new ScopeDefinition(new Intersection(List.of(team,ledger)),List.of())));
                f.activate(f.define(rest,new ScopeDefinition(new Exclusion(ledger,List.of(team)),List.of())));
                var old = obtain(team,both,rest);
                f.repository.storeResource(claim("one","orders",Map.of("team","ledger"),"orders","orders"));
                assertEquals(STALE,commit(old));
                assertEquals(1,count(both));
                assertEquals(0,count(rest));
                put("one","second");
                assertEquals(1,count(rest));
                f.limits.setWork(1);
                put("one","overflow");
                f.limits.setWork(4096);
                assertThrows(InvalidBasis.class,() -> obtain(both));
                obtain(restricted);
            }
            case DELEGATION -> {
                var remote = new Address(SCOPE,"two","remote");
                var union = new ScopeDefinition(new Union(List.of(ledger,restricted)),List.of());
                var stamp = f.define(remote,union);
                assertThrows(InvalidBasis.class,() -> obtain(remote));
                var pin = f.grant(new ScopeGrant(ledger,remote));
                var alternate = f.grant(ScopeGrant.namespace(ledger,"two",true,false));
                f.activate(stamp);
                var old = obtain(remote);
                f.run(() -> { f.catalog.revoke(pin); return null; });
                assertEquals(old.entries(),obtain(remote).entries());
                f.run(() -> { f.catalog.revoke(alternate); return null; });
                assertThrows(InvalidBasis.class,() -> obtain(remote));
                assertEquals(STALE,commit(old));
            }
            case TOKENS -> {
                protect(ledger,restricted);
                var partial = obtain(ledger);
                assertEquals(STALE,commit(partial));
                var complete = obtain(ledger,restricted);
                var otherIssuer = fixture.basis.replica("other-issuer","tenant",java.time.Duration.ofMinutes(5));
                var foreign = otherIssuer.acquire(Set.of(ledger,restricted));
                assertEquals(complete.entries(),foreign.entries());
                assertEquals(STALE,commit(foreign));
                assertEquals(STALE,commit(new Basis(complete.token()+"0",complete.entries(),complete.expiresAt())));
                assertThrows(InvalidBasis.class,() -> put("one","decision"));
                f.signIn("other");
                assertEquals(COMMITTED,commit(complete));
                assertEquals(1,decisions());
            }
            case REPAIR -> {
                var policy = new Address(POLICY,"","gate");
                var binding = new Address(POLICY_BINDING,"","attach");
                var any = new PolicyRule.State(PolicyRule.Presence.ANY,List.of());
                var wildcard = new PolicyRule("*",new TypeKey("*","*"),"*",null,any,any);
                var attached = policyBinding(binding,new ScopePolicy.Binding(policy,List.of(wildcard)));
                f.apply(null,policy(policy,new ScopePolicy(List.of(ledger))));
                for (var kind : List.of("ResourceScope","ResourceScopeBinding","ResourceScopePolicy","ResourceScopePolicyBinding")) {
                    String alias = "short-" + kind.toLowerCase(Locale.ROOT);
                    f.run(() -> {
                        f.insert(SCOPE.apiVersion(),"Aliases","",alias,new AliasesSpec(SCOPE.apiVersion(),kind,List.of(alias)),null);
                        var row = db.jdbc.queryForMap("select * from resources where kind='aliases' and name=?",alias);
                        var change = new Change("create",Optional.empty(),Optional.of(RepositoryParticipation.stored(row)));
                        f.coordinator.current().record(change);
                        f.catalog.apply(change);
                        return null;
                    });
                    for (var spelling : List.of(kind,alias.toUpperCase(Locale.ROOT))) {
                        var explicit = new PolicyRule("*",new TypeKey(SCOPE.apiVersion(),spelling),"*",null,any,any);
                        assertThrows(IllegalArgumentException.class,() -> f.apply(null,
                                policyBinding(binding,new ScopePolicy.Binding(policy,List.of(explicit)))));
                    }
                }
                f.apply(null,attached);
                f.run(() -> { f.catalog.delete(ledger); return null; });
                f.protect("default");
                f.signIn("reader");
                assertThrows(UnauthorisedAccessException.class,() -> f.apply(attached,null));
                f.signIn("admin");
                assertThrows(UnauthorisedAccessException.class,() -> f.run(() -> {
                    f.apply(attached,null);
                    put("one","decision");
                    return null;
                }));
                assertEquals(0,decisions());
                assertThrows(UnauthorisedAccessException.class,() -> put("one","decision"));
                f.apply(attached,null);
                assertEquals(List.of("admin"),db.jdbc.queryForList("""
                        select actor from scope_admin_audit where kind='ResourceScopePolicyBinding' and verb='delete'
                        """,String.class));
            }
            case ROLLBACK -> {
                serviceRollback();
                f.signIn("admin");
                put("one","orders");
                var old = obtain(ledger);
                for (int stage=1;stage<=3;stage++) {
                    int stop = stage;
                    assertThrows(java.io.IOException.class,() -> f.run(() -> {
                        put("one","decision");
                        if (stop>=2) f.repository.moveResource(CLAIM.apiVersion(),"one",CLAIM.kind(),"orders","two","moved");
                        if (stop>=3) f.repository.deleteResource(CLAIM.apiVersion(),CLAIM.kind(),"two","moved");
                        throw new java.io.IOException("abort");
                    }));
                    assertEquals(0,decisions());
                    assertEquals(old.entries(),obtain(ledger).entries());
                    assertEquals("orders",first(old,ledger).members().getFirst().address().name());
                }
            }
            case DELIVERY -> {
                var store = new IntentStore(db.jdbc,null,f.limits);
                var commits = new ConditionalCommit(f.catalog,fixture.service);
                var basis = obtain(ledger);
                var request = new Request("deliver","create",target,Optional.of(basis.token()),false);
                var keys = new ArrayList<String>();
                var receipt = commits.execute(request,new byte[]{1},() -> {
                    String id = f.coordinator.current().deliveryKey();
                    keys.add(id);
                    var event = new org.chthonios.knative.model.Publication("urn:review",id,"review","correlation",
                            Map.of(),f.mapper.readTree("{}"));
                    store.stage(new ScopeIntent(target,"test","digest",event));
                    if (keys.size()==1) throw new java.sql.SQLException("retry","40001");
                    return null;
                });
                assertEquals(List.of(keys.getFirst(),keys.getFirst()),keys);
                assertEquals(receipt,commits.execute(request,new byte[]{1},() -> fail("receipt replayed work")));
                var first = store.claim(5,30000);
                db.jdbc.update("update scope_intent set due_at=0");
                var restarted = new IntentStore(db.jdbc,null,f.limits);
                var next = restarted.claim(5,30000);
                assertEquals(first.key(),next.key());
                restarted.finish(next,"delivered",0);
                assertNull(restarted.claim(5,30000));
                assertEquals(1,db.jdbc.queryForObject("select count(*) from scope_intent",Integer.class));
            }
        }
    }
}
