package org.chthonios.iac.service.scope;

import java.util.*;
import java.util.concurrent.*;
import java.util.stream.IntStream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.jdbc.core.RowMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.chthonios.iac.service.scope.ScopeGraphTest.CLAIM;
import static org.chthonios.iac.service.scope.ScopeDefinition.*;
import static org.chthonios.iac.service.scope.ScopePredicate.*;

class ScopeBenchmarkTest {
    static List<String> engines() { return ScopeDatabase.engines(); }
    @ParameterizedTest @MethodSource("engines")
    void targetLast(String engine) throws Exception {
        try (var contract = new ScopeContract(engine)) {
            contract.targetLast(Boolean.getBoolean("scope.largeRecovery") ? 50000 : 96);
        }
    }

    private static long micros(long start) { return (System.nanoTime()-start)/1000; }

    @ParameterizedTest @MethodSource("engines")
    void enteringClaim(String engine) throws Exception {
        var m = new ScopeMaintenanceTest();
        var f = m.f;
        try (var db = m.setup(engine)) {
            m.declarations();
            f.activate(f.define(f.b,f.select("two")));
            var generation = m.generation(m.refutations);
            var ids = IntStream.range(0,50000).mapToObj(i -> "ref-"+i).toList();
            var meter = new ScopeAcceptanceTest.Meter(db) {
                int expanded;
                @Override public <T> List<T> query(String sql, RowMapper<T> mapper, Object... args) {
                    var rows = super.query(sql,mapper,args);
                    if (sql.contains("from scope_join_key") && sql.contains("bucket=?")) {
                        assertTrue(sql.contains("limit ?"));
                        expanded += rows.size();
                    }
                    return rows;
                }
            };
            m.maintenance = new ScopeMaintenance(meter,f.limits,f.catalog,f.graph,new CandidateIndex(meter,f.limits,f.catalog));
            // Bulk-load the exact dormant projections and source rows outside the measured transaction.
            db.tx.executeWithoutResult(s -> {
                db.jdbc.batchUpdate("""
                        insert into resources(id,api_version,kind,kind_val,namespace,namespace_val,name,name_val,i0)
                        values(?,'test.org/v1','statement','Statement','one','one',?,?,1)
                        """,ids,500,(ps,id) -> { for (int i=1;i<=3;i++) ps.setString(i,id); });
                db.jdbc.batchUpdate("""
                        insert into scope_join_key(generation,bucket,source_id,join_value,source_image) values(?,?,?,'n1',?)
                        """,ids,500,(ps,id) -> {
                    ps.setObject(1,generation);
                    ps.setString(2,ReferenceIndex.digest("n1"));
                    ps.setString(3,id);
                    ps.setString(4,f.mapper.writeValueAsString(m.image(m.statement,id,"1")));
                });
            });
            var start = System.nanoTime();
            var claim = m.image(CLAIM,"zz-target","1");
            f.run(() -> {
                f.insert(CLAIM.apiVersion(),CLAIM.kind(),"one","claim",Map.of(),null);
                db.jdbc.update("update resources set id='zz-target',i0=1 where name='claim'");
                m.apply(m.change(null,claim));
                return null;
            });
            System.out.printf("SCOPE %s refs=50000 expanded=%d candidates=%d commit_us=%d%n",
                    engine,meter.expanded,meter.scannedCandidates,micros(start));
            assertTrue(meter.expanded>0 && meter.expanded<=f.limits.getWork()+1);
            assertNull(m.generation(m.refutations));
            assertNotNull(m.generation(f.b));
            assertEquals(50001,db.jdbc.queryForObject("select count(*) from resources",Integer.class));
        } finally { m.clear(); }
    }

    @ParameterizedTest @MethodSource("engines")
    void broadRules(String engine) throws Exception {
        var m = new ScopeMaintenanceTest();
        var f = m.f;
        try (var db = m.setup(engine)) {
            var absent = new ScopePredicate(Source.LABEL,"omitted",Scalar.STRING,Operator.DOES_NOT_EXIST,List.of());
            var rule = new Rule(CLAIM,List.of("one"),List.of(absent));
            var meter = new ScopeAcceptanceTest.Meter(db);
            m.maintenance = new ScopeMaintenance(meter,f.limits,f.catalog,f.graph,new CandidateIndex(meter,f.limits,f.catalog));
            assertEquals(64,f.limits.getBucket());
            f.limits.setBucket(128); // Measure one level above the chosen deployment default.
            int installed = 0;
            for (int count : List.of(1,16,64,128)) {
                while (installed<count) m.define(m.scope("broad-"+installed++),new Select(List.of(rule)));
                meter.scannedCandidates=0;
                long start = System.nanoTime();
                m.apply(m.change(null,m.image(CLAIM,"enter-"+count,"1")));
                System.out.printf("SCOPE %s broad=%d candidates=%d commit_us=%d%n",engine,count,
                        meter.scannedCandidates,micros(start));
                assertEquals(count,meter.scannedCandidates);
                assertFalse(meter.globalScan);
                assertTrue(m.members(m.scope("broad-0")).contains("enter-"+count));
            }
            assertThrows(IllegalArgumentException.class, () -> m.define(m.scope("extra"),new Select(List.of(rule))));
        } finally { m.clear(); }
    }

    @ParameterizedTest @MethodSource("engines")
    void retention(String engine) throws Exception {
        var w = new ScopeWriterTest();
        try (var db = w.setup(engine)) {
            var rebuild = ScopeAcceptanceTest.rebuild(w);
            for (int n : List.of(8,64,128)) {
                var generation = rebuild.start(w.state().instance());
                var inputs = IntStream.range(0,n).mapToObj(i -> w.item("row-"+n+"-"+i)).toList();
                w.repository.storeResources(inputs);
                int retained = db.jdbc.queryForObject("select original_count from scope_checkpoint where generation=?",
                        Integer.class,generation);
                assertEquals(n,retained);
                long start = System.nanoTime();
                int rounds=0;
                do {
                    rebuild.catchUp(generation);
                    assertTrue(++rounds<16);
                } while (!rebuild.promote(generation));
                var elapsed = micros(start);
                assertEquals(ScopeAcceptanceTest.fullRecompute(db),w.committedMembers());
                System.out.printf("SCOPE %s resources=%d retained=%d rounds=%d catchup_us=%d%n",engine,
                        w.committedMembers().size(),retained,rounds,elapsed);
            }
            w.f.limits.setRetention(1);
            rebuild.start(w.state().instance());
            w.repository.storeResources(List.of(w.item("overflow-1"),w.item("overflow-2")));
            assertEquals("RETENTION",db.jdbc.queryForObject("select failure_reason from scope_instance",String.class));
            assertEquals(1,db.jdbc.queryForObject("select failures from scope_instance",Integer.class));
            try (var worker = new IntentDispatcher(new IntentStore(db.jdbc,null,w.f.limits),
                    intent -> fail("No pending messages"),5,30000,5000)) {
                long start = System.nanoTime();
                for (int i=0;i<10;i++) assertFalse(worker.dispatchNext());
                System.out.printf("SCOPE %s empty_poll_mean_us=%d%n",engine,micros(start)/10);
            }
        } finally { w.clear(); }
    }

    @ParameterizedTest @MethodSource("engines")
    void contention(String engine) throws Exception {
        var w = new ScopeWriterTest();
        try (var db = w.setup(engine); var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var attempting = new CountDownLatch(1);
            var meter = new org.springframework.jdbc.core.JdbcTemplate(db.jdbc.getDataSource()) {
                int locks;
                long wait;
                @Override public int update(String sql, Object... args) {
                    if (!sql.startsWith("update scope_fence")) return super.update(sql,args);
                    locks++;
                    long start = System.nanoTime();
                    attempting.countDown();
                    try { return super.update(sql,args); }
                    finally { wait += micros(start); }
                }
            };
            var other = new ScopeCoordinator(new org.chthonios.iac.conf.ScopeConfiguration()
                    .scopeTransaction(db.jdbc.getDataSource()),new ScopeStore(db.jdbc),3,
                    new ScopeFences(meter,db.readiness),new IndexTrust());
            Future<Integer> waiting = w.f.run(() -> {
                var peer = pool.submit(() -> other.run(new Request("peer","get",w.f.a,Optional.empty(),false),
                        () -> db.jdbc.queryForObject("select count(*) from resources",Integer.class)));
                assertTrue(attempting.await(10,TimeUnit.SECONDS));
                w.repository.storeResources(IntStream.range(0,16).mapToObj(i -> w.item("locked-"+i)).toList());
                return peer;
            });
            assertEquals(16,waiting.get(20,TimeUnit.SECONDS));
            assertTrue(meter.locks>=1);
            assertEquals(meter.locks-1,db.readiness.retries());
            System.out.printf("SCOPE %s competing_writers=2 locks=%d wait_us=%d retries=%d%n",
                    engine,meter.locks,meter.wait,db.readiness.retries());
        } finally { w.clear(); }
    }

    @ParameterizedTest @MethodSource("engines")
    void reverseFanOut(String engine) throws Exception {
        var m = new ScopeMaintenanceTest();
        var f = m.f;
        try (var db = m.setup(engine)) {
            f.activate(f.define(f.a,f.select("one")));
            m.define(m.overlap,new Select(List.of(m.rule(m.statement))));
            int installed=0;
            for (int n : List.of(1,8,32)) {
                while (installed<n) m.define(m.scope("dependent-"+installed++),new Union(List.of(f.a,m.overlap)));
                long start = System.nanoTime();
                m.apply(m.change(null,m.image(CLAIM,"add-"+n,"1")));
                System.out.printf("SCOPE %s fanout=%d commit_us=%d%n",engine,n,micros(start));
                assertTrue(m.members(m.scope("dependent-"+(n-1))).contains("add-"+n));
            }
            assertThrows(IllegalArgumentException.class, () -> m.define(m.scope("extra"),new Union(List.of(f.a,m.overlap))));
        } finally { m.clear(); }
    }

    @ParameterizedTest @MethodSource("engines")
    void closure(String engine) throws Exception {
        var f = new ScopeGraphTest();
        try (var db = f.setup(engine)) {
            var nodes = IntStream.range(0,129).mapToObj(i -> UUID.randomUUID()).toList();
            f.run(() -> {
                db.jdbc.batchUpdate("""
                        insert into scope_instance(instance,api_version,kind,namespace,name,definition,revision)
                        values(?,'iac.chthonios.org/v1','ResourceScope','one',?,?,?)
                        """,nodes,128,(ps,id) -> {
                    ps.setObject(1,id);
                    ps.setString(2,id.toString());
                    ps.setObject(3,UUID.randomUUID());
                    ps.setObject(4,UUID.randomUUID());
                });
                String edge = "insert into scope_dependency(upstream,downstream) values(?,?)";
                for (int i=1;i<128;i++) db.jdbc.update(edge,nodes.get(i),nodes.get((i-1)/16));
                // A shared chain adds five levels to a three-level 16-way tree.
                for (int i=121;i<126;i++) db.jdbc.update(edge,nodes.get(i+1),nodes.get(i));
                long start = System.nanoTime();
                assertEquals(128,f.graph.dependencies(nodes.getFirst()).size());
                System.out.printf("SCOPE %s depth=8 inputs=16 closure=128 lookup_us=%d%n",engine,micros(start));
                db.jdbc.update(edge,nodes.getLast(),nodes.get(127));
                var rejected = assertThrows(IllegalArgumentException.class, () -> f.graph.validate(nodes.getFirst()));
                assertTrue(rejected.getMessage().contains("closure"));
                return null;
            });
        } finally { f.clear(); }
    }
}
