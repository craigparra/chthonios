package org.chthonios.iac.service.scope;

import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAC;

/** Private recovery driver shared by all IAC replicas. No publication dependency. */
@Component
public final class GenerationActivation {
    private final ScopeRebuild rebuild;
    private final JdbcTemplate jdbc;
    private final ScopeCatalog catalog;
    private final ScopeGraph graph;
    private final ScopeLimits limits;

    GenerationActivation(ScopeRebuild rebuild, @Qualifier(JDBC_TEMPLATE_IAC) JdbcTemplate jdbc,
                         ScopeCatalog catalog, ScopeGraph graph, ScopeLimits limits) {
        this.rebuild = rebuild;
        this.jdbc = jdbc;
        this.catalog = catalog;
        this.graph = graph;
        this.limits = limits;
    }

    /** Makes a finished generation current. Returns false when it is not ready. */
    boolean activate(UUID generation) throws Exception { return rebuild.promote(generation); }

    /** Poll by indexed due time, including previously Ready instances whose
     * partition epoch may have changed without touching the instance row. */
    public void recover() throws Exception {
        if (jdbc.queryForList("select 1 from scope_instance limit 1").isEmpty()
                && jdbc.queryForList("select 1 from scope_retired limit 1").isEmpty()) return;
        record Job(UUID instance, UUID generation) {}
        Job job = rebuild.fenced(() -> {
            collect();
            long now = System.currentTimeMillis();
            var due = jdbc.query("""
                    select instance,building_generation from scope_instance
                    where check_at<=? order by check_at,instance limit 1
                    """, (rs, n) -> new Job(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)), now);
            if (due.isEmpty()) return null;
            var next = due.getFirst();
            jdbc.update("update scope_instance set check_at=? where instance=?", now, next.instance());
            if (next.generation() != null) return next;
            if (catalog.stamp(next.instance()).generation() != null || !catalog.eligible(next.instance())) return null;
            // A fenced partition can retire an active pointer without visiting
            // individual instances. Release its stale rows when the poll reaches it.
            if (!jdbc.queryForList("""
                    select 1 from scope_instance where instance=? and active_generation is not null
                    """, next.instance()).isEmpty()) ScopeStore.invalidate(jdbc, next.instance());
            for (UUID id : graph.inputs(next.instance())) {
                if (catalog.stamp(id).generation() == null) return null;
            }
            return next;
        });
        if (job != null && job.generation() == null) {
            try {
                rebuild.fenced(() -> {
                    if (!jdbc.queryForList("""
                            select 1 from scope_instance where instance=? and building_generation is null
                            """, job.instance()).isEmpty() && catalog.stamp(job.instance()).generation() == null)
                        rebuild.register(job.instance());
                    return null;
                });
            } catch (Exception rejected) {
                rebuild.fenced(() -> jdbc.update("""
                        update scope_instance set recovery_state='Failed',failure_reason='REGISTRATION',failures=failures+1,check_at=?
                        where instance=? and building_generation is null and active_generation is null
                        """, System.currentTimeMillis() + 1000, job.instance()));
            }
        }
        // One live build progresses on every tick, independently of the
        // number of ready scopes in the due-time sweep. The registration
        // limit bounds the number of checkpoints considered here.
        UUID generation = job != null && job.generation() != null ? job.generation() : rebuild.fenced(() -> {
            var builds = jdbc.queryForList("""
                    select c.generation from scope_checkpoint c
                    join scope_instance i on i.building_generation=c.generation
                    order by i.check_at,c.generation limit 1
                    """, UUID.class);
            if (builds.isEmpty()) return null;
            UUID next = builds.getFirst();
            jdbc.update("update scope_instance set check_at=? where building_generation=?",
                    System.currentTimeMillis(), next);
            return next;
        });
        if (generation == null) return;
        try {
            rebuild.catchUp(generation);
            activate(generation);
        } catch (Exception failure) {
            rebuild.failed(generation);
        }
    }

    /** Delete a bounded page before relying on cascading foreign keys. */
    private void collect() {
        var retired = jdbc.queryForList("select generation from scope_retired limit 1", UUID.class);
        if (retired.isEmpty()) return;
        var generation = retired.getFirst();
        for (var pair : List.of("scope_member resource_id", "scope_join_key source_id", "scope_witness target_id",
                "scope_original resource_id", "scope_capture sequence_no")) {
            var parts = pair.split(" ");
            if (jdbc.update("""
                    delete from %1$s where generation=? and %2$s in
                    (select %2$s from %1$s where generation=? limit ?)
                    """.formatted(parts[0], parts[1]), generation, generation, limits.getPage()) == limits.getPage()) return;
        }
        jdbc.update("delete from scope_generation where generation=?", generation);
    }
}
