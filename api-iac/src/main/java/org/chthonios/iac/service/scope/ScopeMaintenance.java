package org.chthonios.iac.service.scope;

import java.util.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAC;
import static org.chthonios.iac.service.scope.ScopeTypes.require;

/** Runs once under the outer operation's configuration fence, before commit. */
@Component
final class ScopeMaintenance {
    private static final String ALL = "partition:all";
    private final JdbcTemplate jdbc;
    private final ScopeLimits limits;
    private final ChangeCapture capture;
    private final ScopeCatalog catalog;
    private final ScopeGraph graph;
    private final CandidateIndex candidates;

    ScopeMaintenance(@Qualifier(JDBC_TEMPLATE_IAC) JdbcTemplate jdbc, ScopeLimits limits,
                     ScopeCatalog catalog, ScopeGraph graph, CandidateIndex candidates) {
        this.jdbc = jdbc;
        this.capture = new ChangeCapture(jdbc,limits);
        this.limits = limits;
        this.catalog = catalog;
        this.graph = graph;
        this.candidates = candidates;
    }

    /** Returns the partition key for a resource's type and namespace. */
    static String partition(Address address) {
        return partition(address.type(), address.namespace());
    }

    private static String partition(TypeKey type, String ns) {
        return "partition:" + ReferenceIndex.digest(type.apiVersion().length() + ":" + type.apiVersion()
                + type.kindKey().length() + ":" + type.kindKey() + ns);
    }

    private void verifyShadow(UUID instance, UUID generation) {
        require(!jdbc.queryForList("""
                select 1 from scope_generation g join scope_instance i
                on g.instance=i.instance and g.definition=i.definition
                where g.generation=? and g.instance=?
                and (i.active_generation is null or i.active_generation<>g.generation)
                """, Integer.class, generation, instance).isEmpty(), "Invalid shadow generation");
    }

    /** Register once per fresh generation, at the fenced snapshot boundary.
     * Promotion must check pinned() again and must never refresh a stale pin. */
    void pin(UUID instance, UUID generation) {
        verifyShadow(instance, generation);
        var partitions = new LinkedHashSet<String>();
        var work = new WorkBudget(limits.getWork());
        for (var id : graph.dependencies(instance)) {
            for (var rule : CandidateIndex.direct(catalog.definition(id))) {
                work.charge(1L + rule.namespaces().size());
                for (var ns : rule.namespaces()) partitions.add(partition(rule.type(), ns));
            }
        }
        partitions.add(ALL); // Sentinel installed last.
        for (String key : partitions) {
            if (jdbc.queryForList("select epoch from scope_fence where fence_key=?", Long.class, key).isEmpty()) {
                jdbc.update("insert into scope_fence values(?,0)", key);
            }
            require(jdbc.update("""
                    insert into scope_partition(generation,fence_key,epoch)
                    select ?,fence_key,epoch from scope_fence where fence_key=?
                    """, generation, key) == 1, "Missing partition fence");
        }
    }

    /** Returns the partition keys that a generation depends on. */
    Set<String> partitions(UUID generation) { return capture.partitions(generation); }

    /** Returns whether nothing that a generation depends on has changed. */
    boolean pinned(UUID generation) {
        return ScopeStore.pinned(jdbc, generation);
    }

    private void fence(List<Change> history) {
        // The reserve bounds distinct database fences. A bulk write in one
        // partition still needs only one fence, regardless of its row count.
        var keys = new TreeSet<String>();
        for (var change : history) {
            change.before().map(Image::address).map(ScopeMaintenance::partition).ifPresent(keys::add);
            change.after().map(Image::address).map(ScopeMaintenance::partition).ifPresent(keys::add);
            if (keys.size() > limits.getCapture()) {
                keys.clear();
                keys.add(ALL);
                break;
            }
        }
        for (String key : keys) {
            if (jdbc.update("update scope_fence set epoch=epoch+1 where fence_key=?", key) == 0) {
                // No activation has registered this partition yet.
                jdbc.update("insert into scope_fence values(?,1)", key);
            }
        }
    }

    private Map<String,Change> net(List<Change> history, WorkBudget work) {
        work.charge(history.size());
        var result = new HashMap<String, Change>();
        for (var change : history) {
            change.before().ifPresent(image -> {
                var previous = result.get(image.id());
                result.put(image.id(), new Change(change.verb(),
                        previous == null ? change.before() : previous.before(), Optional.empty()));
            });
            change.after().ifPresent(image -> {
                var previous = result.get(image.id());
                result.put(image.id(), new Change(change.verb(),
                        previous == null ? Optional.empty() : previous.before(), change.after()));
            });
        }
        result.values().removeIf(delta -> delta.before().isEmpty() && delta.after().isEmpty());
        return result;
    }

    /** Updates scopes for the changes in an operation and captures them for builds. Rolls back on failure. */
    void apply(ScopeOperation operation) {
        try {
            var changes = operation.changes();
            maintain(changes);
            capture.append(changes);
        } catch (RuntimeException | Error failure) {
            operation.rollback();
            throw failure;
        }
    }

    private void maintain(List<Change> history) {
        if (history.isEmpty()) return;
        var work = new WorkBudget(limits.getWork());
        Map<String,Change> mutations;
        List<UUID> order;
        try {
            mutations = net(history, work);
            var roots = new HashSet<UUID>();
            for (var mutation : mutations.values()) roots.addAll(candidates.lookup(mutation, work));
            order = graph.affected(roots, work);
        } catch (CandidateIndex.Overflow overflow) {
            jdbc.update("update scope_runtime set overflows=overflows+1 where singleton=1");
            fence(history);
            return;
        }
        // The entire invalidation list is known and bounded by closure before
        // the first expansion or membership write. Never expose partial work.
        try {
            var generations = new HashMap<Address,UUID>();
            var contributions = new SetContributions(jdbc, work, mutations, generations);
            for (var id : order) {
                var stamp = catalog.stamp(id, work);
                if (stamp.generation() == null) continue;
                generations.put(stamp.scope(), stamp.generation());
                var definition = catalog.definition(id);
                for (var input : ScopeCatalog.inputs(definition.operation())) {
                    work.charge(1);
                    generations.computeIfAbsent(ScopeCatalog.canonical(input), key -> catalog.stamp(key, work).generation());
                }
                if (contributions.update(stamp.scope(), definition)) {
                    require(jdbc.update("""
                            update scope_instance set revision=? where instance=? and active_generation=?
                            """, UUID.randomUUID(), id, stamp.generation()) == 1, "Changed scope generation");
                }
            }
        } catch (CandidateIndex.Overflow overflow) {
            jdbc.update("update scope_runtime set overflows=overflows+1 where singleton=1");
            for (UUID id : order) {
                ScopeStore.invalidate(jdbc,id);
            }
        }
    }

    /** Seed successive snapshot pages as creates, then replay whole committed
     * transactions. Use private generations for the entire input closure.
     * Overflow escapes so the rebuild transaction rolls back, never promotes. */
    void seed(UUID instance, Map<UUID,UUID> shadow, List<Change> changes) {
        seed(instance, shadow, changes, null);
    }

    /** Adds source resources to the generations of a scope being built. Refuses a build that was abandoned. */
    void seed(UUID instance, Map<UUID,UUID> shadow, List<Change> changes, SetContributions.Snapshot snapshot) {
        UUID owner = Objects.requireNonNull(shadow.get(instance));
        require(!jdbc.queryForList("""
                select 1 from scope_checkpoint c join scope_instance i on i.building_generation=c.generation
                join scope_runtime r on r.singleton=1 and r.producer_version=c.producer_version
                where c.generation=? and i.instance=? and i.recovery_state='Building'
                """,owner,instance).isEmpty(), "Abandoned scope generation");
        var work = new WorkBudget(limits.getCapture());
        var generations = new HashMap<Address, UUID>();
        var pass = new SetContributions(jdbc, work, net(changes, work), generations, snapshot);
        for (var id : graph.dependencies(instance)) {
            var stamp = catalog.stamp(id, work);
            var generation = Objects.requireNonNull(shadow.get(id));
            require(!jdbc.queryForList("""
                    select 1 from scope_shadow where generation=? and owner_generation=?
                    """,generation,owner).isEmpty(), "Unregistered shadow input");
            verifyShadow(id, generation);
            require(ScopeStore.pinned(jdbc, generation, work), "Stale partition snapshot");
            generations.put(stamp.scope(), generation);
            pass.update(stamp.scope(), catalog.definition(id));
        }
    }
}
