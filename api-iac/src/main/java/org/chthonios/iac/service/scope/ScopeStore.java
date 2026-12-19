package org.chthonios.iac.service.scope;

import java.util.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAC;

/** Stores scopes and their current stamps. */
@Component
final class ScopeStore {
    private static final String KEY = " where api_version=? and kind=? and namespace=? and name=?";
    private static final Comparator<Address> ORDER = Comparator.comparing((Address a) -> a.type().apiVersion())
            .thenComparing(a -> a.type().kindKey()).thenComparing(Address::namespace).thenComparing(Address::name);
    private final JdbcTemplate jdbc;

    private final TransactionTemplate mandatoryTransaction;

    ScopeStore(@Qualifier(JDBC_TEMPLATE_IAC) JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        mandatoryTransaction = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
        mandatoryTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_MANDATORY);
    }

    /** Returns whether nothing that a generation depends on has changed. */
    static boolean pinned(JdbcTemplate jdbc, UUID generation) {
        return pinned(jdbc, generation, null);
    }

    // A standalone read checks one generation bounded at registration. During
    // maintenance, count every row across all current, side and shadow inputs.
    /** Returns whether nothing that a generation depends on has changed, charging the work to a budget. */
    static boolean pinned(JdbcTemplate jdbc, UUID generation, WorkBudget work) {
        record Pin(boolean sentinel, boolean current) {}
        var pins = jdbc.query("""
                select p.fence_key, p.epoch, f.epoch from (
                    select fence_key, epoch from scope_partition where generation=? limit ?
                ) p join scope_fence f on f.fence_key=p.fence_key
                """, (rs, row) -> new Pin("partition:all".equals(rs.getString(1)), rs.getLong(2) == rs.getLong(3)),
                generation, work == null ? Integer.MAX_VALUE : work.probe());
        if (work != null) work.charge(pins.size());
        return pins.stream().anyMatch(Pin::sentinel) && pins.stream().allMatch(Pin::current);
    }

    /** Returns a stamp without its generation when that generation is out of date. */
    static Stamp checked(JdbcTemplate jdbc, Stamp stamp, WorkBudget work) {
        if (stamp.generation() == null || pinned(jdbc, stamp.generation(), work)) return stamp;
        return new Stamp(stamp.scope(), stamp.instance(), stamp.definition(), null, stamp.revision());
    }

    /** Returns the stamp of a scope that has a current generation. */
    Optional<Stamp> current(Address key) {
        return jdbc.query("select instance,definition,active_generation,revision from scope_instance" + KEY
                        + " and active_generation is not null",
                (rs, i) -> new Stamp(key, rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                        rs.getObject(3, UUID.class), rs.getObject(4, UUID.class)),
                key.type().apiVersion(), key.type().kind(), key.namespace(), key.name()).stream().findFirst()
                .filter(stamp -> pinned(jdbc, stamp.generation()));
    }

    /** Holds existing scope rows until the enclosing IAC transaction completes.
     * Admission and missing-key handling also need the configuration fence. */
    void lock(Collection<Address> keys) {
        mandatoryTransaction.executeWithoutResult(status -> lockRows(keys));
    }

    private void lockRows(Collection<Address> keys) {
        var ordered = new TreeSet<>(ORDER);
        ordered.addAll(keys);
        for (Address key : ordered) {
            jdbc.queryForList("select instance from scope_instance" + KEY + " for update", UUID.class,
                    key.type().apiVersion(), key.type().kind(), key.namespace(), key.name());
        }
    }

    /** Makes a scope unavailable until it is built again. */
    void invalidate(UUID instance) {
        invalidate(jdbc,instance);
    }

    /** Makes a scope unavailable until it is built again, and retires its generations. */
    static void invalidate(JdbcTemplate jdbc, UUID instance) {
        jdbc.query("""
                select active_generation,building_generation from scope_instance where instance=?
                """, (org.springframework.jdbc.core.RowCallbackHandler) row -> {
            UUID active = row.getObject(1,UUID.class);
            if (active != null) jdbc.update("insert into scope_retired values(?)",active);
            ChangeCapture.retire(jdbc,row.getObject(2,UUID.class));
        },instance);
        ScopeTypes.require(jdbc.update("""
                update scope_instance set active_generation=null,building_generation=null,
                recovery_state='Invalid', check_at=0 where instance=?
                """,instance)==1, "Missing scope to invalidate");
    }
}
