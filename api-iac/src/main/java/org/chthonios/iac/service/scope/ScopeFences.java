package org.chthonios.iac.service.scope;

import java.util.Collection;
import java.util.TreeSet;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAC;

@Component
final class ScopeFences {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate mandatory;

    ScopeFences(@Qualifier(JDBC_TEMPLATE_IAC) JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        mandatory = new TransactionTemplate(new JdbcTransactionManager(jdbc.getDataSource()));
        mandatory.setPropagationBehavior(TransactionDefinition.PROPAGATION_MANDATORY);
    }

    void acquire(Collection<String> keys) {
        var ordered = new TreeSet<>(keys);
        mandatory.executeWithoutResult(status -> {
            // Always write the seeded range first. This orders even absent buckets
            // and forces an old snapshot waiting on another writer to abort.
            if (!advance("configuration")) throw new IllegalStateException("Missing configuration fence");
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
