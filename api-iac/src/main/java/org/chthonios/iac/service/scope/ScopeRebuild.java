package org.chthonios.iac.service.scope;

import java.util.*;
import java.util.concurrent.Callable;
import org.chthonios.iac.service.repository.DatabaseResourceRepository;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAC;
import static org.chthonios.iac.service.scope.ChangeCapture.JSON;
import static org.chthonios.iac.service.scope.ScopeDefinition.*;
import static org.chthonios.iac.service.scope.ScopePredicate.Scalar;
import static org.chthonios.iac.service.scope.ScopeTypes.require;

/** Builds a scope's contents again in the background, and makes them current when they are complete. */
@Component
final class ScopeRebuild {
    private final JdbcTemplate jdbc;
    private final ScopeCoordinator coordinator;
    private final ScopeGraph graph;
    private final ScopeCatalog catalog;
    private final ScopeAuthority authority;
    private final ScopeLimits limits;
    private final ScopeMaintenance maintenance;
    private final RepositoryParticipation writer;
    private final DatabaseResourceRepository repository;
    private final IndexTrust trust;

    ScopeRebuild(@Qualifier(JDBC_TEMPLATE_IAC) JdbcTemplate jdbc, ScopeCoordinator coordinator, ScopeGraph graph,
                 ScopeCatalog catalog, ScopeAuthority authority, ScopeLimits limits, ScopeMaintenance maintenance,
                 RepositoryParticipation writer, DatabaseResourceRepository repository, IndexTrust trust) {
        this.jdbc = jdbc;
        this.coordinator = coordinator;
        this.graph = graph;
        this.catalog = catalog;
        this.authority = authority;
        this.limits = limits;
        this.maintenance = maintenance;
        this.writer = writer;
        this.repository = repository;
        this.trust = trust;
    }

    private record Inputs(UUID instance, Map<UUID, UUID> generations,
                          Map<UUID, UUID> upstream, Set<TypeKey> indexed, List<UUID> references) {}
    private record Checkpoint(UUID generation, Inputs inputs, String scan, boolean scanned,
                              long cursor, long watermark, int originals, int page, int stage, String source) {}

    /** Runs one step of a build in its own transaction. */
    <T> T fenced(Callable<T> task) throws Exception {
        require(coordinator.active() == null, "Rebuild needs a separate transaction");
        return coordinator.run(new Request(UUID.randomUUID().toString(), "rebuild", null, Optional.empty(), false), task);
    }

    /** Returns whether a scope is {@code Ready}, {@code Building}, {@code Failed} or {@code Invalid}. */
    String state(UUID instance) {
        String state = jdbc.queryForObject("select recovery_state from scope_instance where instance=?",
                String.class, instance);
        if (state.equals("Building")) return state;
        if (catalog.stamp(instance).generation() != null) return "Ready";
        return state.equals("Failed") ? state : "Invalid";
    }

    /** Starts building a scope and returns the new generation. */
    UUID start(UUID instance) throws Exception {
        return fenced(() -> register(instance));
    }

    /**
     * Registers a build within the active operation, retiring any build already running. Returns the new generation.
     */
    UUID register(UUID instance) {
        coordinator.current();
        require(jdbc.queryForList("select generation from scope_retired limit ?", UUID.class, limits.getClosure())
                .size() < limits.getClosure(), "Scope retirement backlog");
        List<UUID> order = graph.dependencies(instance);
        authority.refresh(order);
        require(catalog.eligible(instance), "Unavailable rebuild input");
        var indexed = indexes(order);
        UUID old = jdbc.queryForObject("select building_generation from scope_instance where instance=?",
                UUID.class, instance);
        if (old == null) {
            require(jdbc.queryForList("""
                    select generation from scope_checkpoint limit ?
                    """, UUID.class, limits.getFanOut()).size() < limits.getFanOut(), "Scope capture limit");
        } else ChangeCapture.retire(jdbc, old);

        UUID owner = UUID.randomUUID();
        var shadow = new LinkedHashMap<UUID, UUID>();
        var upstream = new HashMap<UUID, UUID>();
        for (UUID id : order) {
            var stamp = catalog.stamp(id);
            if (!id.equals(instance)) {
                require(stamp.generation() != null, "Unready upstream generation");
                upstream.put(id, stamp.generation());
            }
            UUID generation = id.equals(instance) ? owner : UUID.randomUUID();
            jdbc.update("insert into scope_generation values(?,?,?)", generation, id, stamp.definition());
            jdbc.update("insert into scope_shadow values(?,?)", generation, owner);
            maintenance.pin(id, generation);
            shadow.put(id, generation);
        }
        var references = order.stream().filter(id -> catalog.definition(id).operation() instanceof Reference)
                .map(shadow::get).toList();
        var inputs = new Inputs(instance, shadow, upstream, indexed, references);
        jdbc.update("""
                insert into scope_checkpoint(generation,capture_cursor,inputs,producer_version,reference_stage)
                values(?,0,?,?,?)
                """, owner, JSON.writeValueAsString(inputs), trust.fingerprint(), references.isEmpty() ? -1 : 0);
        jdbc.update("""
                update scope_instance set building_generation=?,recovery_state='Building',check_at=? where instance=?
                """, owner, System.currentTimeMillis(), instance);
        return owner;
    }

    /** Resolve logical fields even for empty collections. The configuration
     * fence and invalidation on both old and new policy names protect this plan. */
    private Set<TypeKey> indexes(List<UUID> order) {
        var fields = new HashMap<TypeKey, Map<String, Scalar>>();
        for (UUID id : order) {
            var definition = catalog.definition(id);
            for (var rule : CandidateIndex.direct(definition)) {
                for (var p : rule.predicates()) if (p.source() == ScopePredicate.Source.INDEX)
                    check(fields, rule.type(), p.key(), p.scalar());
            }
            if (definition.operation() instanceof Reference ref) {
                check(fields, ref.source().type(), ref.sourceIndex(), ref.scalar());
                if (ref.end() instanceof IndexedValue value)
                    check(fields, ref.targetType(), value.index(), ref.scalar());
            }
            for (var sensitivity : definition.sensitivity()) {
                for (var key : sensitivity.indexes()) check(fields, sensitivity.type(), key, null);
            }
        }
        return Set.copyOf(fields.keySet());
    }

    private void check(Map<TypeKey, Map<String, Scalar>> fields, TypeKey type, String name, Scalar expected) {
        var actual = fields.computeIfAbsent(type, key -> writer.indexFields(key, trust, limits)).get(name);
        require(actual != null && (expected == null || actual == expected), "Unavailable logical index");
    }

    private Checkpoint load(UUID generation) {
        var checkpoints = jdbc.query("""
                select c.inputs,c.scan_cursor,c.scanned,c.capture_cursor,c.watermark,c.original_count,c.page_size,
                       c.reference_stage,c.source_cursor
                from scope_checkpoint c join scope_instance i on i.building_generation=c.generation
                where c.generation=? and i.recovery_state='Building' and c.producer_version=?
                """, (rs, n) -> new Checkpoint(generation, JSON.readValue(rs.getString(1), Inputs.class),
                rs.getString(2), rs.getBoolean(3), rs.getLong(4), rs.getLong(5), rs.getInt(6), rs.getInt(7),
                rs.getInt(8), rs.getString(9)), generation, trust.fingerprint());
        require(!checkpoints.isEmpty(), "Abandoned scope generation");
        var checkpoint = checkpoints.getFirst();
        var inputs = checkpoint.inputs();
        require(generation.equals(inputs.generations().get(inputs.instance())), "Changed generation owner");
        var order = graph.dependencies(inputs.instance());
        require(inputs.generations().keySet().equals(Set.copyOf(order)), "Changed inputs");
        for (UUID id : order) {
            UUID shadow = inputs.generations().get(id);
            require(!jdbc.queryForList("""
                    select 1 from scope_shadow s join scope_generation g on s.generation=g.generation
                    join scope_instance i on i.instance=g.instance and i.definition=g.definition
                    where s.owner_generation=? and s.generation=? and i.instance=?
                    """,generation,shadow,id).isEmpty() && maintenance.pinned(shadow), "Stale scope snapshot");
            if (!id.equals(inputs.instance())) {
                require(inputs.upstream().get(id).equals(catalog.stamp(id).generation()), "Changed upstream generation");
            }
        }
        require(catalog.eligible(inputs.instance()), "Lost rebuild authority");
        return checkpoint;
    }

    private static final class SmallerPage extends RuntimeException {
        final int size;
        SmallerPage(int size) { this.size = size; }
    }

    /** Commit one snapshot page or a bounded batch of whole transactions.
     * Release the writer fence between positions. Never split a committed delta. */
    void catchUp(UUID generation) throws Exception {
        try {
            int size = limits.getPage();
            for (int i = 0; i < limits.getPage();) {
                int requested = size;
                try {
                    boolean more = fenced(() -> {
                        var c = load(generation);
                        if (!c.scanned() || c.stage() >= 0) {
                            int page = c.page() == 0 ? requested : Math.min(requested, c.page());
                            try {
                                if (!c.scanned()) scan(c, page);
                                else resolve(c, page);
                            } catch (CandidateIndex.Overflow overflow) {
                                if (page == 1) throw overflow;
                                // Roll back the page, including any CAS reindex writes.
                                throw new SmallerPage(page / 2);
                            }
                            return false;
                        }
                        if (c.cursor() < c.watermark()) replay(c);
                        return c.watermark() - c.cursor() > 1;
                    });
                    if (!more) break;
                    i++;
                } catch (SmallerPage retry) {
                    size = retry.size;
                }
            }
        } catch (Exception failure) {
            failed(generation, failure instanceof CandidateIndex.Overflow
                    ? ChangeCapture.Failure.BUDGET : ChangeCapture.Failure.REPLAY);
            throw failure;
        }
    }

    /** Marks a build as failed while it was being made current. */
    void failed(UUID generation) throws Exception {
        failed(generation, ChangeCapture.Failure.ACTIVATION);
    }

    private void failed(UUID generation, ChangeCapture.Failure reason) throws Exception {
        fenced(() -> { ChangeCapture.fail(jdbc, generation, reason); return null; });
    }

    private void seed(Checkpoint c, List<Change> changes) {
        maintenance.seed(c.inputs().instance(), c.inputs().generations(), changes);
    }

    private void scan(Checkpoint c, int page) throws Exception {
        String cursor = c.scan() == null ? "" : c.scan();
        var partitions = maintenance.partitions(c.generation());
        // Bound each side before merging in database collation order. Deleted
        // rows can appear solely in the copy-on-write side of this union.
        var ids = jdbc.queryForList("""
                select id from (select id from resources where id>? order by id limit ?) r
                union
                select resource_id from (select resource_id from scope_original
                    where generation=? and resource_id>? order by resource_id limit ?) o
                order by 1 limit ?
                """, String.class, cursor, page + 1L, c.generation(), cursor, page + 1L, page + 1L);
        boolean scanned = ids.size() <= page;
        if (!scanned) ids.removeLast();
        var creates = new ArrayList<Change>();
        int remaining = c.originals();
        for (String id : ids) {
            var copy = jdbc.queryForList("select image_data from scope_original where generation=? and resource_id=?",
                    String.class, c.generation(), id);
            Image image;
            if (copy.isEmpty()) {
                var row = jdbc.queryForMap("select * from resources where id=?", id);
                var type = new TypeKey((String) row.get("api_version"), (String) row.get("kind_val"));
                var address = new Address(type, (String) row.get("namespace_val"), (String) row.get("name_val"));
                if (!partitions.contains(ScopeMaintenance.partition(address))) continue;
                image = writer.image(row);
                // Untouched rows predate registration. Verify via the real CAS
                // producer. Any changed result joins this same stream at flush.
                if (c.inputs().indexed().contains(image.address().type())) repository.reIndex(row);
            } else {
                jdbc.update("delete from scope_original where generation=? and resource_id=?", c.generation(), id);
                remaining--;
                if (copy.getFirst() == null) continue;
                image = JSON.readValue(copy.getFirst(), Image.class);
                if (!partitions.contains(ScopeMaintenance.partition(image.address()))) continue;
            }
            creates.add(new Change("create", Optional.empty(), Optional.of(image)));
        }
        require(remaining >= 0 && (!scanned || remaining == 0), "Missing scope snapshot rows");
        maintenance.seed(c.inputs().instance(), c.inputs().generations(), creates,
                new SetContributions.Snapshot(null, List.of()));
        jdbc.update("""
                update scope_checkpoint set scan_cursor=?,scanned=?,original_count=?,page_size=? where generation=?
                """, ids.isEmpty() ? cursor : ids.getLast(), scanned, remaining, page, c.generation());
    }

    /** The source projections are frozen at the registration boundary.
     * Reading them by (generation, source_id) bounds even one huge join.
     * A later stage sees witnesses accumulated across every earlier page.
     * The generation is still private and new writes continue to be captured. */
    private void resolve(Checkpoint c, int page) {
        var stages = c.inputs().references();
        var generation = stages.get(c.stage());
        var sources = jdbc.query("""
                select source_id,source_image from scope_join_key
                where generation=? and source_id>? order by source_id limit ?
                """, (rs, i) -> {
            var image = JSON.readValue(rs.getString(2), Image.class);
            require(image.id().equals(rs.getString(1)), "Changed source projection");
            return image;
        }, generation, Objects.toString(c.source(), ""), page + 1L);
        boolean more = sources.size() > page;
        if (more) sources.removeLast();
        maintenance.seed(c.inputs().instance(), c.inputs().generations(), List.of(),
                new SetContributions.Snapshot(generation, sources));
        int next = more ? c.stage() : c.stage() + 1;
        require(jdbc.update("""
                update scope_checkpoint set reference_stage=?,source_cursor=?,page_size=?
                where generation=? and reference_stage=?
                """, next == stages.size() ? -1 : next, more ? sources.getLast().id() : null, page,
                c.generation(), c.stage()) == 1, "Abandoned reference pass");
    }

    private void replay(Checkpoint c) {
        long next = c.cursor() + 1;
        var data = jdbc.queryForList("select change_data from scope_capture where generation=? and sequence_no=?",
                String.class, c.generation(), next);
        require(!data.isEmpty(), "Lost scope capture");
        seed(c, JSON.readValue(data.getFirst(), ChangeCapture.Batch.class).changes());
        jdbc.update("update scope_checkpoint set capture_cursor=? where generation=?", next, c.generation());
        jdbc.update("delete from scope_capture where generation=? and sequence_no=?", c.generation(), next);
    }

    /** Makes a build current once it has caught up with every change. Returns false while work remains. */
    boolean promote(UUID generation) throws Exception {
        try {
            return fenced(() -> {
                var c = load(generation);
                if (!c.scanned() || c.stage() >= 0 || c.watermark() - c.cursor() > 1) return false;
                UUID instance = c.inputs().instance();
                var order = graph.dependencies(instance);
                authority.refresh(order);
                require(catalog.eligible(instance) && indexes(order).equals(c.inputs().indexed()), "Changed rebuild inputs");
                if (c.cursor() < c.watermark()) replay(c);
                require(!jdbc.queryForList("""
                        select 1 from scope_checkpoint where generation=? and scanned and original_count=0
                        and reference_stage=-1 and capture_cursor=watermark
                        """,generation).isEmpty(), "Incomplete scope snapshot");
                for (UUID id : graph.affected(Set.of(instance))) {
                    if (!id.equals(instance)) ScopeStore.invalidate(jdbc, id);
                }
                jdbc.update("""
                        insert into scope_retired select active_generation from scope_instance
                        where instance=? and active_generation is not null
                        """, instance);
                require(jdbc.update("""
                        update scope_instance set active_generation=?,building_generation=null,
                        revision=?,recovery_state='Ready',failure_reason=null,failures=0,check_at=?
                        where instance=? and building_generation=?
                        """, generation, UUID.randomUUID(), System.currentTimeMillis(), instance, generation) == 1,
                        "Abandoned generation");
                jdbc.update("delete from scope_shadow where generation=?", generation);
                ChangeCapture.retire(jdbc, generation);
                return true;
            });
        } catch (IllegalArgumentException | CandidateIndex.Overflow rejected) {
            failed(generation, rejected instanceof CandidateIndex.Overflow
                    ? ChangeCapture.Failure.BUDGET : ChangeCapture.Failure.ACTIVATION);
            return false;
        }
    }
}
