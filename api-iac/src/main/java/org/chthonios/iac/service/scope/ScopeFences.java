package org.chthonios.iac.service.scope;

import java.util.Collection;
import java.util.TreeSet;
import org.chthonios.iac.conf.ScopeReadiness;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAC;

/** Orders changes that affect each other by locking named fences. */
@Component
final class ScopeFences {
    final ScopeReadiness readiness;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate mandatory;

    ScopeFences(@Qualifier(JDBC_TEMPLATE_IAC) JdbcTemplate jdbc, ScopeReadiness readiness) {
        this.readiness = readiness;
        this.jdbc = jdbc;
        mandatory = new TransactionTemplate(new JdbcTransactionManager(jdbc.getDataSource()));
        mandatory.setPropagationBehavior(TransactionDefinition.PROPAGATION_MANDATORY);
    }

    private record Held(ScopeFences owner) implements TransactionSynchronization {}

    /** Requires a serializable transaction and a database prepared by this version of the index expressions. */
    void requireProducerVersion(String version) {
        jdbc.execute((org.springframework.jdbc.core.ConnectionCallback<Void>) connection -> {
            if (connection.getTransactionIsolation() != java.sql.Connection.TRANSACTION_SERIALIZABLE
                    || connection.getAutoCommit())
                throw new IllegalStateException("Scope operations require serializable transactions");
            return null;
        });
        acquire(java.util.List.of());
        readiness.verifyWriter();
        String installed = jdbc.queryForObject(
                "select case when aliases_ready then producer_version end from scope_runtime where singleton=1", String.class);
        if (!version.equals(installed)) throw new IllegalStateException("Incompatible scope producer configuration or incomplete alias projection");
    }

    /** Locks the configuration fence and then the named fences in order, so that operations cannot deadlock. */
    void acquire(Collection<String> keys) {
        var ordered = new TreeSet<>(keys);
        mandatory.executeWithoutResult(status -> {
            // Always write the seeded range first. This orders even absent buckets
            // and forces an old snapshot waiting on another writer to abort.
            var held = new Held(this);
            if (!TransactionSynchronizationManager.getSynchronizations().contains(held)) {
                if (!advance("configuration")) throw new IllegalStateException("Missing configuration fence");
                TransactionSynchronizationManager.registerSynchronization(held);
            }
            ordered.remove("configuration");
            for (String key : ordered) {
                if (!advance(key)) jdbc.update("insert into scope_fence(fence_key,epoch) values (?,1)", key);
            }
        });
    }

    private boolean advance(String key) {
        return jdbc.update("update scope_fence set epoch=epoch+1 where fence_key=?", key) == 1;
    }
}
