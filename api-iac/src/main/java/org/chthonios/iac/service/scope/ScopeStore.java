package org.chthonios.iac.service.scope;

import java.util.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAC;

@Component
final class ScopeStore {
    private static final String KEY = " where api_version=? and kind=? and namespace=? and name=?";
    private static final Comparator<Address> ORDER = Comparator.comparing((Address a) -> a.type().apiVersion())
            .thenComparing(a -> a.type().kind()).thenComparing(Address::namespace).thenComparing(Address::name);
    private final JdbcTemplate jdbc;

    ScopeStore(@Qualifier(JDBC_TEMPLATE_IAC) JdbcTemplate jdbc) { this.jdbc = jdbc; }

    Optional<Stamp> current(Address key) {
        return jdbc.query("select instance,definition,active_generation,revision from scope_instance" + KEY
                        + " and active_generation is not null",
                (rs, i) -> new Stamp(key, rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                        rs.getObject(3, UUID.class), rs.getObject(4, UUID.class)),
                key.type().apiVersion(), key.type().kind(), key.namespace(), key.name()).stream().findFirst();
    }

    /** Holds existing scope rows until the enclosing IAC transaction completes.
     * Admission and missing-key handling also need the configuration fence. */
    void lock(Collection<Address> keys) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.hasResource(jdbc.getDataSource())) {
            throw new IllegalStateException("Scope locks require the IAC transaction");
        }
        var ordered = new TreeSet<>(ORDER);
        ordered.addAll(keys);
        for (Address key : ordered) {
            jdbc.queryForList("select instance from scope_instance" + KEY + " for update", UUID.class,
                    key.type().apiVersion(), key.type().kind(), key.namespace(), key.name());
        }
    }

    void invalidate(UUID instance) {
        jdbc.update("update scope_instance set active_generation=null where instance=?", instance);
    }
}
