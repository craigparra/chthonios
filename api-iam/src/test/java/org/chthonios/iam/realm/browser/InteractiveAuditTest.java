package org.chthonios.iam.realm.browser;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.chthonios.iam.realm.oauth.CapturedLog;
import org.chthonios.iam.realm.user.IamTestDatabase;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class InteractiveAuditTest {

    @Test
    void neverReportSuccessForRolledBackChanges() {
        var registry = new SimpleMeterRegistry();
        var audit = new InteractiveAudit(registry);
        var counter = registry.counter("iam.interactive.events", "operation", "revocation",
                "application", "context", "status", "success");
        try (var log = new CapturedLog(InteractiveAudit.class); var db = IamTestDatabase.empty()) {
            var transaction = new TransactionTemplate(new JdbcTransactionManager(db));
            transaction.executeWithoutResult(status -> {
                audit.record("revocation", "corporate", "alice", "context", "success", null);
                assertTrue(log.all().isEmpty());
                status.setRollbackOnly();
            });
            assertTrue(log.all().isEmpty());
            assertEquals(0, counter.count());
            transaction.executeWithoutResult(status ->
                    audit.record("revocation", "corporate", "alice", "context", "success", null));
            assertEquals(1, log.all().size());
            assertEquals(1, counter.count());
        }
    }

    @Test
    void onlyAuditContainsIdentityAndCorrelation() {
        var registry = new SimpleMeterRegistry();
        try (var log = new CapturedLog(InteractiveAudit.class)) {
            var audit = new InteractiveAudit(registry);
            for (var id : List.of("first", "second")) {
                audit.record("login", "corporate", "alice", "context", "success", id);
            }
            assertEquals(2, log.all().size());
            assertTrue(log.all().getFirst().contains("subject=alice"));
            assertTrue(log.all().getFirst().contains("correlation=first"));
            assertTrue(log.all().getLast().contains("correlation=second"));
            var counter = registry.get("iam.interactive.events")
                    .tags("operation", "login", "application", "context", "status", "success").counter();
            assertEquals(2, counter.count());
            assertEquals(3, counter.getId().getTags().size());
            audit.record("login", "corporate", "malformed\npassword=secret", null, "denied", null);
            assertFalse(log.all().getLast().contains("secret"));
        }
    }
}
