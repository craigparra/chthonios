package org.chthonios.iac.service.scope;

import java.util.*;
import org.chthonios.iac.service.ResourceLocalCache;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAC;
import static org.chthonios.iac.service.scope.ScopeDefinition.*;
import static org.chthonios.iac.service.scope.ScopePredicate.*;
import static org.chthonios.iac.service.scope.ScopeTypes.require;

/** Finds the scopes that a change to a resource could affect. */
@Component
final class CandidateIndex {
    private final JdbcTemplate jdbc;
    private final ScopeLimits limits;
    private final ScopeCatalog catalog;

    CandidateIndex(@Qualifier(JDBC_TEMPLATE_IAC) JdbcTemplate jdbc, ScopeLimits limits, ScopeCatalog catalog) {
        this.jdbc = jdbc;
        this.limits = limits;
        this.catalog = catalog;
    }

    /** Reports that finding or updating scopes passed its work limit. */
    static final class Overflow extends IllegalStateException {
        Overflow() { super("Scope work budget exceeded"); }
    }

    /** Returns the rules that read resources directly, which only select and reference operations have. */
    static List<Rule> direct(ScopeDefinition definition) {
        return switch (definition.operation()) {
            case Select select -> select.rules();
            case Reference ref -> List.of(ref.source());
            default -> List.of();
        };
    }

    // One necessary condition per conjunction. A hash collision can only add
    // candidates, never grant membership. Numeric equality ignores scale.
    private static String key(String namespace, Source source, String name, JsonNode value) {
        String scalar = value == null ? "" : value.isNumber()
                ? value.decimalValue().stripTrailingZeros().toString() : value.toString();
        String text = namespace.length() + ":" + namespace + source + name.length() + ":" + name + scalar;
        return ReferenceIndex.digest(text);
    }

    private static Set<String> anchors(String ns, Rule rule) {
        for (var p : rule.predicates()) {
            if (p.operator() == Operator.EQUALS || p.operator() == Operator.IN) {
                var keys = new HashSet<String>();
                for (var value : p.operands()) keys.add(key(ns, p.source(), p.key(), value));
                return keys;
            }
        }
        for (var p : rule.predicates()) {
            if (p.operator() != Operator.DOES_NOT_EXIST) return Set.of(key(ns, p.source(), p.key(), null));
        }
        return Set.of(key(ns, null, "", null));
    }

    private record Field(TypeKey type, String namespace, String name, Scalar scalar) {}

    /** Replaces the index entries of a scope with those of a new definition. */
    void install(UUID id, ScopeDefinition definition) {
        jdbc.update("delete from scope_candidate where instance=?", id);
        jdbc.update("delete from scope_producer where instance=?", id);
        jdbc.update("delete from scope_index_field where instance=?", id);
        var producers = new HashSet<TypeKey>();
        var fields = new HashSet<Field>();
        long work = 0;
        int number = 0;
        for (var rule : direct(definition)) {
            var type = rule.type();
            for (var ns : rule.namespaces()) {
                for (var p : rule.predicates()) {
                    work += 1L + p.operands().size();
                    require(work <= limits.getWork(), "Scope predicate budget");
                    if (p.source() == Source.INDEX) {
                        producers.add(type);
                        fields.add(new Field(type, ns, p.key(), p.scalar()));
                    }
                }
                for (var bucket : anchors(ns, rule)) {
                    require(++work <= limits.getWork(), "Scope projection budget");
                    jdbc.update("insert into scope_candidate values(?,?,?,?,?)",
                            type.apiVersion(), type.kindKey(), bucket, id, number);
                    require(bucket(type, bucket).size() <= limits.getBucket(), "Scope candidate bucket limit");
                }
            }
            number++;
        }
        if (definition.operation() instanceof Reference ref) {
            producers.add(ref.source().type());
            if (ref.end() instanceof IndexedValue) producers.add(ref.targetType());
        }
        for (var sensitivity : definition.sensitivity()) {
            work += 1L + sensitivity.indexes().size();
            for (var path : sensitivity.paths()) work += 1L + path.size();
            require(work <= limits.getWork(), "Scope sensitivity budget");
            if (!sensitivity.indexes().isEmpty()) producers.add(sensitivity.type());
        }
        for (var field : fields) {
            jdbc.update("insert into scope_index_field values(?,?,?,?,?,?)", field.type().apiVersion(),
                    field.type().kindKey(), field.namespace(), id, field.name(), field.scalar().name());
        }
        var names = new HashSet<String>();
        for (var type : producers) {
            names.add(type.kind());
            names.add(ResourceLocalCache.qualifiedResourceIndexPolicyName(type.apiVersion(), type.kind()));
        }
        for (var name : names) jdbc.update("insert into scope_producer values(?,?)", name.toLowerCase(Locale.ROOT), id);
    }

    private List<UUID> bucket(TypeKey type, String bucket) {
        return jdbc.queryForList("""
                select instance from scope_candidate where api_version=? and kind=? and bucket=? limit ?
                """, UUID.class, type.apiVersion(), type.kindKey(), bucket, limits.getBucket() + 1L);
    }

    /** Returns the active scopes that a change could affect. */
    Set<UUID> lookup(Change change) {
        return lookup(change, new WorkBudget(limits.getWork()));
    }

    /** Returns the active scopes that a change could affect, charging the work to a budget. */
    Set<UUID> lookup(Change change, WorkBudget work) {
        var search = new Search(work);
        change.before().ifPresent(search::include);
        change.after().ifPresent(search::include);
        return Set.copyOf(search.result);
    }

    private final class Search {
        final Set<UUID> result = new HashSet<>();
        final WorkBudget work;
        final Map<UUID,Boolean> active = new HashMap<>();

        // Invalid declarations retain their buckets for admission and recovery.
        // Never demand their retired projections from ordinary writers.
        /** Returns whether a scope has a current generation, checking each scope once. */
        boolean active(UUID id) {
            return active.computeIfAbsent(id, key -> catalog.stamp(key, work).generation() != null);
        }

        Search(WorkBudget work) { this.work = work; }

        /** Adds the scopes whose rules could match one state of a resource. */
        void include(Image image) {
            var type = image.address().type();
            var ns = image.address().namespace();
            record Projection(UUID instance, String name, Scalar scalar) {}
            var fields = jdbc.query("""
                    select instance, field_name, scalar_type from scope_index_field
                    where api_version=? and kind=? and namespace=? limit ?
                    """, (rs, i) -> new Projection(rs.getObject(1, UUID.class), rs.getString(2), Scalar.valueOf(rs.getString(3))),
                    type.apiVersion(), type.kindKey(), ns, work.probe());
            work.charge(fields.size());
            // An absent result is a failed projection. Only explicit index null is missing.
            for (var field : fields) {
                if (!active(field.instance())) continue;
                var value = image.index(field.name());
                require(value.isNull() || field.scalar().accepts(value), "Incompatible index value");
            }
            var keys = new HashSet<String>();
            keys.add(key(ns, null, "", null));
            var metadata = image.body().path("metadata");
            project(keys, ns, Source.LABEL, metadata.path("labels").properties());
            project(keys, ns, Source.ANNOTATION, metadata.path("annotations").properties());
            project(keys, ns, Source.INDEX, image.indexes().entrySet());
            var candidates = new HashSet<UUID>();
            for (var key : keys) {
                work.charge(1);
                var hits = bucket(type, key);
                if (hits.size() > limits.getBucket()) throw new Overflow();
                work.charge(hits.size());
                candidates.addAll(hits);
            }
            for (var id : candidates) {
                if (active(id) && work.matches(direct(catalog.definition(id)), image)) result.add(id);
            }
            // Bound the raw index walk as well as the result, including retired and shadow generations.
            var inverse = jdbc.queryForList("""
                    select generation from scope_member where resource_id=? limit ?
                    """, UUID.class, image.id(), limits.getBucket() + 1L);
            if (inverse.size() > limits.getBucket()) throw new Overflow();
            work.charge(inverse.size());
            for (var generation : inverse) {
                result.addAll(jdbc.queryForList("""
                        select g.instance from scope_generation g join scope_instance i on i.instance=g.instance
                        where g.generation=? and i.active_generation=g.generation
                        """, UUID.class, generation));
            }
        }

        /** Adds the search keys for the labels, annotations or indexes of a resource. */
        void project(Set<String> keys, String ns, Source source, Collection<Map.Entry<String,JsonNode>> entries) {
            work.charge(entries.size());
            for (var entry : entries) {
                var value = entry.getValue();
                if (source == Source.INDEX && value.isNull()) continue;
                keys.add(key(ns, source, entry.getKey(), null));
                if (!value.isContainer()) keys.add(key(ns, source, entry.getKey(), value));
            }
        }
    }
}
