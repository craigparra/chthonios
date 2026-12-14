package org.chthonios.iam.realm.browser;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.chthonios.iam.realm.oauth.CapturedLog;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class InteractiveAuditTest {

    @Test
    void neverReportSuccessForRolledBackChanges() {
        var audit = new InteractiveAudit(new SimpleMeterRegistry());
        try (var log = new CapturedLog(InteractiveAudit.class)) {
            TransactionSynchronizationManager.initSynchronization();
            try {
                audit.record("revocation", "corporate", "alice", "context", "success", null);
                assertTrue(log.all().isEmpty());
                var actions = TransactionSynchronizationManager.getSynchronizations();
                assertEquals(1, actions.size());
                actions.getFirst().afterCommit();
                assertEquals(1, log.all().size());
            } finally {
                TransactionSynchronizationManager.clearSynchronization();
            }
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
