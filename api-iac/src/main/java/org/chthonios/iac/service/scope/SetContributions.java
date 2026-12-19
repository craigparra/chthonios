package org.chthonios.iac.service.scope;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.chthonios.iac.service.scope.ScopeDefinition.*;

/** One topological pass. The keyed input member rows themselves are the
 * contributions. Read their final values only after all inputs have settled. */
final class SetContributions {
    // On the initial pass only record source projections and witnesses.
    // Then resolve each reference's sources once all its inputs have settled.
    /** The source resources read for a generation that is being built. */
    record Snapshot(UUID generation, List<Image> sources) {}
    private final Snapshot snapshot;
    private final JdbcTemplate jdbc;
    private final WorkBudget work;
    private final Map<String, Change> mutations;
    private final Map<Address, UUID> generations;
    private final Map<Address, Map<String, Change>> propagated = new HashMap<>();

    SetContributions(JdbcTemplate jdbc, WorkBudget work, Map<String, Change> mutations, Map<Address, UUID> generations) {
        this(jdbc, work, mutations, generations, null);
    }

    SetContributions(JdbcTemplate jdbc, WorkBudget work, Map<String, Change> mutations,
                     Map<Address, UUID> generations, Snapshot snapshot) {
        this.snapshot = snapshot;
        this.jdbc = jdbc;
        this.work = work;
        this.mutations = mutations;
        this.generations = generations;
    }

    private UUID generation(Address scope) {
        return Objects.requireNonNull(generations.get(ScopeCatalog.canonical(scope)), "Inactive scope input");
    }

    private boolean contains(Address scope, String id) {
        work.charge(1);
        return !jdbc.queryForList("select 1 from scope_member where generation=? and resource_id=?",
                Integer.class, generation(scope), id).isEmpty();
    }

    private Map<String,Change> changes(Address scope) {
        return propagated.getOrDefault(ScopeCatalog.canonical(scope), Map.of());
    }

    /** Include indirect entries and exits. Actual writes always supply the
     * complete before and after images, even at a node whose revision is unchanged. */
    private Map<String,Change> candidates(Operation operation, ReferenceIndex reference, UUID generation) {
        work.charge(mutations.size());
        var affected = new HashMap<>(mutations);
        if (operation instanceof Reference ref) {
            mutations.forEach((id, mutation) -> reference.source(id, mutation.after()));
            for (var delta : changes(ref.targetScope()).values()) {
                work.charge(1);
                for (String id : reference.targetsChanged(delta, snapshot == null)) {
                    affected.computeIfAbsent(id, key -> indirect(reference.projection(key)));
                }
            }
            if (snapshot != null) {
                affected.clear();
                if (generation.equals(snapshot.generation())) {
                    work.charge(snapshot.sources().size());
                    for (var source : snapshot.sources()) {
                        affected.put(source.id(), new Change("create", Optional.empty(), Optional.of(source)));
                    }
                }
            }
        } else {
            for (var input : ScopeCatalog.inputs(operation)) {
                var contributions = changes(input);
                work.charge(1L + contributions.size());
                contributions.forEach((id, delta) -> affected.computeIfAbsent(id,
                        key -> indirect(delta.after().or(delta::before).orElseThrow())));
            }
        }
        return affected;
    }

    private Change indirect(Image image) {
        return new Change("membership", Optional.of(image), Optional.of(image));
    }

    private boolean selected(Operation operation, ReferenceIndex reference, Image image) {
        return switch (operation) {
            case Select select -> work.matches(select.rules(), image);
            case Union union -> union.inputs().stream().anyMatch(input -> contains(input, image.id()));
            case Intersection intersection -> intersection.inputs().stream().allMatch(input -> contains(input, image.id()));
            case Exclusion exclusion -> contains(exclusion.base(), image.id())
                    && exclusion.exclusions().stream().noneMatch(input -> contains(input, image.id()));
            case Reference ignored -> reference.member(image.id());
        };
    }

    /** Updates the members that a scope takes from its inputs. Returns whether its membership changed. */
    boolean update(Address address, ScopeDefinition definition) {
        var operation = definition.operation();
        var generation = generation(address);
        var reference = operation instanceof Reference ref ? new ReferenceIndex(jdbc, generation, ref, work) : null;
        var output = new HashMap<String,Change>();
        boolean changed = false;
        for (var entry : candidates(operation, reference, generation).entrySet()) {
            var id = entry.getKey();
            var mutation = entry.getValue();
            boolean before = contains(address, id);
            boolean after = mutation.after().filter(image -> selected(operation, reference, image)).isPresent();
            if (!before && !after) continue;
            if (before != after) {
                changed = true;
                if (after) jdbc.update("insert into scope_member values(?,?)", generation, id);
                else jdbc.update("delete from scope_member where generation=? and resource_id=?", generation, id);
            } else if (!mutations.containsKey(id)) {
                // Witness-only change. The member and all its join keys are unchanged.
                continue;
            } else {
                work.sensitivity(definition);
                changed |= new ScopeSensitivity(definition).changed(mutation.before().orElseThrow(),
                        mutation.after().orElseThrow());
            }
            output.put(id, new Change(mutation.verb(), before ? mutation.before() : Optional.empty(),
                    after ? mutation.after() : Optional.empty()));
        }
        propagated.put(address, output);
        return changed;
    }
}
