package org.chthonios.iac.service.scope;

import java.util.*;
import java.time.Instant;
import tools.jackson.databind.JsonNode;
import org.chthonios.iac.model.core.Resource;
import java.util.concurrent.*;
import org.chthonios.iac.conf.ScopeReadiness;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import static org.chthonios.core.bus.Headers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.chthonios.iac.service.scope.ScopeWriterTest.*;

class ScopeAcceptanceTest {
    static List<String> engines() { return ScopeDatabase.engines(); }

    static ScopeRebuild rebuild(ScopeWriterTest w) {
        var f = w.f;
        return new ScopeRebuild(f.db.jdbc, f.coordinator, f.graph, f.catalog, f.authority, f.limits,
                (ScopeMaintenance) ReflectionTestUtils.getField(w.writer, "maintenance"), w.writer, w.repository,
                (IndexTrust) ReflectionTestUtils.getField(f.coordinator, "trust"));
    }

    static Set<String> fullRecompute(ScopeDatabase db) {
        return Set.copyOf(db.jdbc.queryForList("""
                select id from resources where api_version=? and kind_val=? and namespace_val='one'
                """, String.class, API, KIND));
    }

    @ParameterizedTest @MethodSource("engines")
    void activationRace(String engine) throws Exception {
        var a = new ScopeWriterTest();
        var peer = new ScopeWriterTest();
        try (var db = a.setup(engine); var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            peer.connect(db, false);
            a.f.signIn("admin");
            var old = a.bases.acquire(Set.of(a.f.a));
            var rebuild = rebuild(a);
            var generation = rebuild.start(a.state().instance());
            rebuild.catchUp(generation);
            var cutover = peer.f.run(() -> {
                peer.repository.storeResource(peer.item("counterexample"));
                return ScopeRaceTest.waiting(pool,a.f,() -> rebuild.promote(generation));
            });
            assertTrue(cutover.get(15,TimeUnit.SECONDS));
            assertEquals(fullRecompute(db), a.committedMembers());

            var replacement = rebuild.start(a.state().instance());
            rebuild.catchUp(replacement);
            // Promotion owns its transaction. Wait at beforeCommit, after
            // switching the pointer but before the new generation is visible.
            var arrivals = new ArrayList<Future<Resource>>();
            a.f.beforeFence = () -> org.springframework.transaction.support.TransactionSynchronizationManager
                    .registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override public void beforeCommit(boolean readOnly) {
                            try {
                                arrivals.add(ScopeRaceTest.waiting(pool,peer.f,
                                        () -> peer.repository.storeResource(peer.item("after-cutover"))));
                            } catch (Exception e) { throw new AssertionError(e); }
                        }
                    });
            try { assertTrue(rebuild.promote(replacement)); }
            finally { a.f.beforeFence = () -> {}; }
            arrivals.getFirst().get(15,TimeUnit.SECONDS);
            assertEquals(fullRecompute(db), a.committedMembers());
            assertThrows(InvalidBasis.class, () -> a.commits.execute(new Request("stale", "create",
                    new Address(new TypeKey(API,KIND),"one","decision"), Optional.of(old.token()),false),
                    new byte[]{1}, () -> { a.repository.storeResource(a.item("decision")); return null; }));
            assertEquals(0, db.jdbc.queryForObject("select count(*) from scope_receipt", Integer.class));
            assertEquals(1L,db.readiness.rejectedBases());
            assertEquals(0, a.publications() + peer.publications());
        } finally { a.clear(); peer.clear(); }
    }

    @ParameterizedTest @MethodSource("engines")
    void rollout(String engine) throws Exception {
        var f = new ScopeGraphTest();
        try (var db = f.setup(engine)) {
            var legacy = new ScopeReadiness(db.jdbc, f.limits, "", "", "", "");
            boolean readyWithLegacyWriter;
            try { legacy.requireCompatibleWriters(); readyWithLegacyWriter = true; }
            catch (IllegalStateException disabled) { readyWithLegacyWriter = false; }
            assertFalse(readyWithLegacyWriter);
            f.signIn("admin");
            f.define(f.a, f.select("one"));
            var policy = new Address(ScopeCatalog.POLICY, "one", "gate");
            var gate = ScopeCatalog.policy(policy,new ScopePolicy(List.of(f.a)));
            f.apply(null,gate);
            var binding = new Address(ScopeCatalog.POLICY_BINDING,"one","binding");
            var any = new PolicyRule.State(PolicyRule.Presence.ANY,List.of());
            f.apply(null,ScopeCatalog.policyBinding(binding,new ScopePolicy.Binding(policy,List.of(
                    new PolicyRule("*",ScopeGraphTest.CLAIM,"one","decision",any,any)))));
            assertThrows(IllegalStateException.class, () -> db.tx.executeWithoutResult(status -> legacy.initialize()));
            // A broken attachment must still refuse downgrade, even if no policy or scope survives.
            f.apply(gate,null);
            f.run(() -> { f.catalog.delete(f.a); return null; });
            assertThrows(IllegalStateException.class, () -> db.tx.executeWithoutResult(status -> legacy.initialize()));
        } finally { f.clear(); }
    }

    @ParameterizedTest @MethodSource("engines")
    void budget(String engine) throws Exception {
        var fixture = new ScopeMaintenanceTest();
        var f = fixture.f;
        try (var db = fixture.setup(engine)) {
            f.activate(f.define(f.b, f.select("two")));
            for (int i=0; i<4; i++) f.activate(f.define(fixture.scope("broad-"+i), f.select("one")));
            var meter = new Meter(db);
            var index = new CandidateIndex(meter, f.limits, f.catalog);
            var change = fixture.change(null,fixture.image(ScopeGraphTest.CLAIM,"new","1"));
            int configuredBound = f.limits.getBucket();
            assertEquals(4, index.lookup(change).size());
            assertTrue(meter.scannedCandidates > 0 && meter.scannedCandidates <= configuredBound);
            assertFalse(meter.globalScan);
            f.limits.setWork(2);
            fixture.apply(change);
            var store = new ScopeStore(db.jdbc);
            assertTrue(store.current(fixture.scope("broad-0")).isEmpty());
            assertTrue(store.current(f.b).isPresent());
            assertEquals(1L,db.jdbc.queryForObject("select overflows from scope_runtime",Long.class));
        } finally { fixture.clear(); }
    }

    static class Meter extends JdbcTemplate {
        int scannedCandidates;
        boolean globalScan;
        Meter(ScopeDatabase db) { super(db.jdbc.getDataSource()); }

        @Override public <T> List<T> queryForList(String sql, Class<T> type, Object... args) {
            var rows = super.queryForList(sql,type,args);
            if (sql.contains("from scope_candidate")) {
                scannedCandidates += rows.size();
                globalScan |= !sql.contains("bucket=? limit ?");
            }
            globalScan |= sql.contains("from resources") || sql.contains("from scope_instance");
            return rows;
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void transportContract(String engine) throws Exception {
        for (var scenario : ScopeContract.ServerCase.values()) {
            try (var contract = new ScopeContract(engine, Client::new)) {
                contract.run(scenario);
            }
        }
        for (String scenario : List.of("ledgerRace","privacy","reference","recovery","permissions","retry")) {
            try (var contract = new ScopeContract(engine, Client::new)) {
                contract.run(scenario);
            }
        }
    }

    /** Replay the shared histories through the same JSON projections, option
     * validation and receipt binding used by both registered adapters. */
    private static final class Client implements ScopeContract.Client {
        final ScopeGraphTest f;
        final ScopeTransport transport;
        Client(ScopeContract.Services services) {
            f = services.fixture();
            transport = new ScopeTransport(services.bases(),services.pages(),services.commits(),f.authenticator);
        }

        private Address address(JsonNode ref) {
            return new Address(new TypeKey(ref.required("apiVersion").asString(),ref.required("kind").asString()),
                    ref.required("namespace").asString(),ref.required("name").asString());
        }

        public Basis obtain(Set<Address> scopes) throws Exception {
            var refs = scopes.stream().map(key -> Map.of("apiVersion",key.type().apiVersion(),"kind",key.type().kind(),
                    "namespace",key.namespace(),"name",key.name())).toList();
            var result = f.mapper.valueToTree(transport.read(Map.of(IAC_VERB,"observe",IAC_API_VERSION,API,
                    IAC_KIND,"ResourceScope"),f.mapper.writeValueAsString(Map.of("scopes",refs))));
            var entries = new ArrayList<Stamp>();
            for (var stamp : result.required("entries")) {
                entries.add(new Stamp(address(stamp.required("scope")),UUID.fromString(stamp.required("instance").asString()),
                        UUID.fromString(stamp.required("definition").asString()),UUID.fromString(stamp.required("generation").asString()),
                        UUID.fromString(stamp.required("revision").asString())));
            }
            return new Basis(result.required("token").asString(), entries,Instant.parse(result.required("expiresAt").asString()));
        }

        public ScopePage page(String token, Address scope, Optional<String> cursor, int limit) throws Exception {
            var body = new HashMap<String,Object>();
            body.put("limit",limit);
            cursor.ifPresent(value -> body.put("cursor",value));
            var result = f.mapper.valueToTree(transport.read(Map.of(IAC_VERB,"enumerate",IAC_API_VERSION,API,
                    IAC_KIND,"ResourceScope",IAC_NAMESPACE,scope.namespace(),IAC_NAME,scope.name(),ScopeTransport.BASIS,token),
                    f.mapper.writeValueAsString(body)));
            var items = new ArrayList<MemberView>();
            for (var m : result.required("members"))
                items.add(new MemberView(address(m.required("address")),m.required("revision").asString(),
                        m.required("body"),m.required("digest").asString()));
            return new ScopePage(items,Optional.ofNullable(result.get("cursor")).map(JsonNode::asString),
                    ScopePage.Coverage.valueOf(result.required("coverage").asString().toUpperCase(Locale.ROOT)));
        }

        public Optional<ConditionalCommit.Receipt> use(Request request, Resource input) throws Exception {
            var key = request.target();
            var headers = Map.of(IAC_VERB,request.verb(),IAC_API_VERSION,key.type().apiVersion(),IAC_KIND,key.type().kind(),
                    IAC_NAME,key.name(),IAC_NAMESPACE,key.namespace(),IAC_DRY_RUN,String.valueOf(request.preview()),
                    ScopeTransport.ID,request.operationId(),ScopeTransport.BASIS,request.token().orElseThrow());
            var result = f.mapper.valueToTree(transport.use(headers,"contract",f.mapper.writeValueAsBytes(input),
                    () -> { f.repository.storeResource(input); return null; }));
            if (result.path("dryRun").asBoolean(false)) return Optional.empty();
            return Optional.of(new ConditionalCommit.Receipt(result.required("operationId").asString(),
                    Instant.parse(result.required("issuedAt").asString())));
        }
    }
}
