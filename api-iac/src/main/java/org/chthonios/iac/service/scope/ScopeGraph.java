package org.chthonios.iac.service.scope;

import java.util.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAC;
import static org.chthonios.iac.service.scope.ScopeTypes.require;

/** All structural edges, including definitions waiting for grants. */
@Component
final class ScopeGraph {
    private final JdbcTemplate jdbc;
    private final ScopeLimits limits;

    ScopeGraph(@Qualifier(JDBC_TEMPLATE_IAC) JdbcTemplate jdbc, ScopeLimits limits) {
        this.jdbc = jdbc;
        this.limits = limits;
    }

    List<UUID> inputs(UUID id) {
        return adjacent(id, true);
    }

    private List<UUID> adjacent(UUID id, boolean upstream) {
        int bound = upstream ? limits.getInput() : limits.getFanOut();
        String sql = upstream ? "select upstream from scope_dependency where downstream=? order by upstream limit ?"
                : "select downstream from scope_dependency where upstream=? order by downstream limit ?";
        var edges = jdbc.queryForList(sql, UUID.class, id, bound + 1L);
        require(edges.size() <= bound, "Scope edge limit");
        return edges;
    }

    List<UUID> affected(Set<UUID> roots) {
        return new Traversal(false).walk(roots);
    }

    List<UUID> affected(Set<UUID> roots, WorkBudget budget) {
        var traversal = new Traversal(false);
        traversal.budget = budget;
        return traversal.walk(roots);
    }

    List<UUID> dependencies(UUID root) {
        return new Traversal(true).walk(Set.of(root));
    }

    // Replacing a node's inputs can change reach at any ancestor and depth
    // or input closure at any descendant. Check both extremes before commit.
    List<UUID> validate(UUID changed) {
        var up = new Traversal(true);
        var down = new Traversal(false);
        var descendants = down.walk(Set.of(changed));
        var ancestors = up.walk(Set.of(changed));
        for (UUID ancestor : ancestors) down.walk(Set.of(ancestor));
        for (UUID descendant : descendants) up.walk(Set.of(descendant));
        return descendants;
    }

    private final class Traversal {
        final boolean upstream;
        final Map<UUID,List<UUID>> cache = new HashMap<>();
        long work;
        WorkBudget budget;

        void closure(int count) {
            if (count <= limits.getClosure()) return;
            if (budget != null) throw new CandidateIndex.Overflow();
            throw new IllegalArgumentException("Scope closure limit");
        }

        Traversal(boolean upstream) { this.upstream = upstream; }

        List<UUID> walk(Set<UUID> roots) {
            closure(roots.size());
            var heights = new LinkedHashMap<UUID,Integer>();
            var visiting = new HashSet<UUID>();
            for (var root : new TreeSet<>(roots)) visit(root, heights, visiting);
            var order = List.copyOf(heights.keySet());
            return upstream ? order : order.reversed();
        }

        int visit(UUID id, Map<UUID,Integer> heights, Set<UUID> visiting) {
            if (heights.containsKey(id)) return heights.get(id);
            require(visiting.add(id), "Scope cycle");
            require(visiting.size() <= limits.getDepth(), "Scope depth limit");
            closure(visiting.size() + heights.size());
            var edges = cache.computeIfAbsent(id, key -> {
                var result = adjacent(key, upstream);
                if (budget != null) budget.charge(1L + result.size());
                work += 1L + result.size();
                require(work <= limits.getWork(), "Scope graph work limit");
                return result;
            });
            int height = 1;
            for (var edge : edges) height = Math.max(height, 1 + visit(edge, heights, visiting));
            require(height <= limits.getDepth(), "Scope depth limit");
            visiting.remove(id);
            heights.put(id, height);
            return height;
        }
    }
}
