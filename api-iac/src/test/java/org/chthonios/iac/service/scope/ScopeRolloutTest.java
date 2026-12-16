package org.chthonios.iac.service.scope;

import java.util.*;
import org.chthonios.iac.conf.ScopeReadiness;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import static org.junit.jupiter.api.Assertions.*;

class ScopeRolloutTest {
    static List<String> engines() { return ScopeDatabase.engines(); }

    @ParameterizedTest @MethodSource("engines")
    void upgradeAndDrain(String engine) throws Exception {
        try (var db = new ScopeDatabase(engine, true)) {
            var legacy = new ScopeReadiness(db.jdbc,new ScopeLimits(),"","","", "");
            db.tx.executeWithoutResult(status -> legacy.initialize());
            legacy.verifyWriter();
            for (String ack : List.of("old","")) {
                var unverified = new ScopeReadiness(db.jdbc,new ScopeLimits(),ack,"service","tenant", "");
                assertThrows(IllegalStateException.class, unverified::requireCompatibleWriters);
            }
            var missingDomain = new ScopeReadiness(db.jdbc,new ScopeLimits(),"scope-v1","service","", "");
            assertThrows(IllegalStateException.class, () -> db.tx.executeWithoutResult(status -> missingDomain.initialize()));
            db.tx.executeWithoutResult(status -> db.readiness.initialize());
            db.readiness.requireCompatibleWriters();
            assertThrows(IllegalStateException.class, legacy::verifyWriter);
            var limits = new ScopeLimits();
            limits.setBucket(1);
            var incompatible = new ScopeReadiness(db.jdbc,limits,"scope-v1","service","tenant", "");
            assertThrows(IllegalStateException.class, incompatible::requireCompatibleWriters);
            db.jdbc.update("update scope_runtime set writer_protocol='obsolete'");
            assertThrows(IllegalStateException.class, db.readiness::requireCompatibleWriters);
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void disabledAndStaleReplica(String engine) throws Exception {
        var f = new ScopeGraphTest();
        try (var db = new ScopeDatabase(engine,false)) {
            db.readiness = new ScopeReadiness(db.jdbc,f.limits,"","","", "");
            f.connect(db);
            assertEquals("ordinary", f.run(() -> "ordinary"));
            assertThrows(IllegalStateException.class, () -> f.define(f.a,f.select("one")));
            db.readiness = new ScopeReadiness(db.jdbc,f.limits,"scope-v1","service","tenant", "");
            var peer = new ScopeGraphTest();
            peer.connect(db);
            peer.define(f.a,f.select("one"));
            assertThrows(IllegalStateException.class, () -> f.run(() -> fail("Stale writer entered")));
            peer.run(() -> { peer.catalog.delete(f.a); return null; });
            db.readiness = new ScopeReadiness(db.jdbc,f.limits,"","","", "");
            f.catalog.checkProducers();
            assertEquals("ordinary", f.run(() -> "ordinary"));
            assertThrows(IllegalStateException.class, () -> peer.define(peer.b,peer.select("two")));
        } finally { f.clear(); }
    }

    @ParameterizedTest @MethodSource("engines")
    void rejectDisplayKeyCatalog(String engine) throws Exception {
        var f = new ScopeGraphTest();
        try (var db = f.setup(engine)) {
            f.define(f.a, f.select("one"));
            // Simulate the development build that admitted display spelling
            // into candidate buckets and partition fences.
            var previous = org.apache.commons.codec.digest.DigestUtils.sha256Hex(
                    f.mapper.writeValueAsString(List.of("scope-v1", "service", "tenant", f.limits)));
            db.jdbc.update("update scope_runtime set writer_config=?", previous);
            assertThrows(IllegalStateException.class, db.readiness::verifyWriter);
            assertThrows(IllegalStateException.class, f.catalog::checkProducers);
        } finally { f.clear(); }
    }

    @ParameterizedTest @MethodSource("engines")
    void rotationRequiresCurrentConfiguration(String engine) throws Exception {
        var f = new ScopeGraphTest();
        try (var db = f.setup(engine)) {
            f.define(f.a,f.select("one"));
            String pin = db.jdbc.queryForObject("select writer_config from scope_runtime",String.class);
            var old = db.readiness;
            db.readiness = new ScopeReadiness(db.jdbc,f.limits,"scope-v1","rotated","tenant","stale");
            assertThrows(IllegalStateException.class,() -> new ScopeGraphTest().connect(db));
            old.requireCompatibleWriters();
            db.readiness = new ScopeReadiness(db.jdbc,f.limits,"scope-v1","rotated","tenant",pin);
            new ScopeGraphTest().connect(db);
            db.readiness.requireCompatibleWriters();
            assertThrows(IllegalStateException.class,old::requireCompatibleWriters);
            assertThrows(IllegalStateException.class,f.catalog::checkProducers);
            db.readiness = new ScopeReadiness(db.jdbc,f.limits,"","","",pin);
            assertThrows(IllegalStateException.class,() -> new ScopeGraphTest().connect(db));
        } finally { f.clear(); }
    }
}
