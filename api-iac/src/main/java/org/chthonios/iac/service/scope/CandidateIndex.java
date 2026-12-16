package org.chthonios.iac.service.scope;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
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

    static final class Overflow extends IllegalStateException {
        Overflow() { super("Scope candidate budget exceeded"); }
    }

    private static List<Rule> direct(ScopeDefinition definition) {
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
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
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
                            type.apiVersion(), type.kind(), bucket, id, number);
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
                    field.type().kind(), field.namespace(), id, field.name(), field.scalar().name());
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
                """, UUID.class, type.apiVersion(), type.kind(), bucket, limits.getBucket() + 1L);
    }

    Set<UUID> lookup(Change change) {
        var search = new Search();
        change.before().ifPresent(search::include);
        change.after().ifPresent(search::include);
        return Set.copyOf(search.result);
    }

    private final class Search {
        final Set<UUID> result = new HashSet<>();
        int remaining = limits.getWork();

        void charge(int amount) {
            if (amount > remaining) throw new Overflow();
            remaining -= amount;
        }

        void include(Image image) {
            var type = image.address().type();
            var ns = image.address().namespace();
            var fields = jdbc.query("""
                    select field_name, scalar_type from scope_index_field
                    where api_version=? and kind=? and namespace=? limit ?
                    """, (rs, i) -> new Field(type, ns, rs.getString(1), Scalar.valueOf(rs.getString(2))),
                    type.apiVersion(), type.kind(), ns, remaining + 1L);
            charge(fields.size());
            // An absent result is a failed projection. Only explicit index null is missing.
            for (var field : fields) {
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
                charge(1);
                var hits = bucket(type, key);
                if (hits.size() > limits.getBucket()) throw new Overflow();
                charge(hits.size());
                candidates.addAll(hits);
            }
            for (var id : candidates) {
                if (direct(catalog.definition(id)).stream().anyMatch(rule -> rule.matches(image))) result.add(id);
            }
            var inverse = jdbc.queryForList("""
                    select g.instance from scope_member m join scope_generation g on g.generation=m.generation
                    join scope_instance i on i.instance=g.instance and i.active_generation=g.generation
                    where m.resource_id=? limit ?
                    """, UUID.class, image.id(), limits.getBucket() + 1L);
            if (inverse.size() > limits.getBucket()) throw new Overflow();
            charge(inverse.size());
            result.addAll(inverse);
        }

        void project(Set<String> keys, String ns, Source source, Collection<Map.Entry<String,JsonNode>> entries) {
            charge(entries.size());
            for (var entry : entries) {
                var value = entry.getValue();
                if (source == Source.INDEX && value.isNull()) continue;
                keys.add(key(ns, source, entry.getKey(), null));
                if (!value.isContainer()) keys.add(key(ns, source, entry.getKey(), value));
            }
        }
    }
}
