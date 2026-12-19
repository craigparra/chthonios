package org.chthonios.iac.service.scope;

import java.util.*;
import static org.chthonios.iac.service.scope.PolicyIndex.*;

/** Collect requirements for every requested address, effective step and net mutation. */
record ScopeRequirements(PolicyIndex index) {
    /** Result-dependent matches wait for the captured SQL images. */
    Set<Address> unconditional(Request request) throws UnavailablePolicy {
        if (index.jdbc().queryForList("select 1 from scope_policy_binding limit 1").isEmpty()) return Set.of();
        var work = new WorkBudget(index.limits().getWork());
        var target = index.requestedTarget(request.target(), work);
        var matched = new HashSet<UUID>();
        var always = new PolicyRule.State(PolicyRule.Presence.ANY, List.of());
        index.match(target.resolved(), request.verb(), rule ->
                rule.before().equals(always) && rule.after().equals(always), matched, work);
        return index.resolve(matched, work);
    }

    /** Returns every scope that the policies require for the changes in an operation. */
    Set<Address> required(ScopeOperation operation) throws UnavailablePolicy {
        if (index.coordinator().current() != operation) throw new IllegalStateException("Expected active operation");
        if (index.jdbc().queryForList("select 1 from scope_policy_binding limit 1").isEmpty()) return Set.of();
        var work = new WorkBudget(index.limits().getWork());
        var requested = new HashMap<Address,Set<String>>();
        var resolved = new HashSet<Address>();
        var matched = new HashSet<UUID>();
        for (var request : operation.actions()) {
            work.charge(1);
            if (request.target() == null) continue;
            var target = index.requestedTarget(request.target(), work);
            resolved.add(target.resolved());
            // An unchanged stored parent can share a spelling with another
            // kind's alias. Match its own state even when only a child changed.
            var literal = target.literal();
            if (!literal.equals(target.resolved()) && !index.jdbc().queryForList("""
                    select 1 from resources where api_version=? and kind=? and namespace=? and name=? limit 1
                    """, literal.type().apiVersion(), literal.type().kind(), literal.namespace(), literal.name()).isEmpty())
                resolved.add(literal);
            requested.computeIfAbsent(target.resolved(), ignored -> new HashSet<>()).add(request.verb());
            requested.computeIfAbsent(target.literal(), ignored -> new HashSet<>()).add(request.verb());
        }

        var changed = new HashSet<Address>();
        var history = new HashMap<String,List<Change>>();
        for (var change : operation.changes()) {
            work.charge(1);
            var id = change.before().or(change::after).orElseThrow().id();
            history.computeIfAbsent(id, ignored -> new ArrayList<>()).add(change);
        }
        for (var steps : history.values()) {
            var actions = new HashSet<String>();
            for (var step : steps) {
                actions.add(step.verb());
                match(step, Set.of(), requested, changed, matched, work);
            }
            if (steps.size() == 1) continue;
            var first = steps.getFirst();
            var last = steps.getLast();
            if (first.before().isEmpty() && last.after().isEmpty()) continue;
            // Preserve earlier verbs (e.g. move followed by update) on the net transition.
            match(new Change(last.verb(), first.before(), last.after()), actions, requested, changed, matched, work);
        }

        // A custom action may never write its own target. Its requested verb
        // still applies, with the unchanged stored state on both sides.
        for (var key : resolved) {
            if (changed.contains(key) || ScopeCatalog.administrative(key.type())) continue;
            Optional<Image> image = key.name().isEmpty() ? Optional.empty() : index.jdbc().queryForList("""
                    select * from resources where api_version=? and kind=? and namespace=? and name=?
                    """, key.type().apiVersion(), key.type().kind(), key.namespace(), key.name())
                    .stream().findFirst().map(RepositoryParticipation::stored);
            for (var verb : requested.get(key)) index.match(key, verb, new Change(verb, image, image), matched, work);
        }
        return index.resolve(matched, work);
    }

    private void match(Change change, Set<String> actions,
                       Map<Address,Set<String>> requested, Set<Address> changed, Set<UUID> matched, WorkBudget work) {
        for (var key : endpoints(change)) {
            changed.add(key);
            var verbs = verbs(change);
            verbs.addAll(actions);
            verbs.addAll(requested.getOrDefault(key, Set.of()));
            verbs.addAll(requested.getOrDefault(new Address(key.type(), key.namespace(), ""), Set.of()));
            for (String verb : verbs) index.match(key, verb, change, matched, work);
        }
    }
}
