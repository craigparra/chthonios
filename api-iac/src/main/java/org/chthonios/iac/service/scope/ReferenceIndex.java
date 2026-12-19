package org.chthonios.iac.service.scope;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import static org.chthonios.iac.service.scope.ScopeDefinition.*;
import static org.chthonios.iac.service.scope.ScopeTypes.require;

/** Private to a single generation of a qualified reference definition. */
final class ReferenceIndex {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();
    private final JdbcTemplate jdbc;
    private final UUID generation;
    private final Reference relation;
    private final WorkBudget work;

    ReferenceIndex(JdbcTemplate jdbc, UUID generation, Reference relation, WorkBudget work) {
        this.jdbc = jdbc;
        this.generation = generation;
        this.relation = relation;
        this.work = work;
    }

    /** Returns the SHA-256 digest of a value in hexadecimal. */
    static String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    // The digest only narrows the lookup. Compare complete canonical, typed keys.
    private String value(JsonNode node) {
        if (node.isNull()) return null;
        require(node.isString() || node.isNumber() || node.isBoolean(), "Expected scalar join value");
        require(relation.scalar() == null || relation.scalar().accepts(node), "Incompatible join result");
        if (relation.end() instanceof QualifiedName)
            return JSON.writeValueAsString(node.stringValue().toLowerCase(Locale.ROOT));
        if (node.isNumber()) return "n" + node.decimalValue().stripTrailingZeros();
        return node.toString();
    }

    private String targetKey(Address target, Image image) {
        require(target.equals(image.address()), "Mismatched target image");
        if (!relation.targetType().equals(target.type()) || !relation.targetNamespace().equals(target.namespace())) {
            return null;
        }
        return switch (relation.end()) {
            case QualifiedName ignored -> JSON.writeValueAsString(target.name());
            case IndexedValue indexed -> value(image.index(indexed.index()));
        };
    }

    /** Returns the sources that refer to a target. */
    Set<String> sources(Address target, Image image) {
        String key = targetKey(target, image);
        if (key == null) return Set.of();
        work.charge(1);
        var rows = jdbc.query("""
                select source_id,join_value from scope_join_key where generation=? and bucket=? limit ?
                """, (rs, i) -> key.equals(rs.getString(2)) ? rs.getString(1) : null,
                generation, digest(key), work.probe());
        work.charge(rows.size());
        rows.removeIf(Objects::isNull);
        return Set.copyOf(rows);
    }

    // Keep the source projection even with no witnesses. An indirect change
    // only needs its address and index fields for the next reference in a chain.
    /** Replaces the stored reference of one source after it changes. */
    void source(String id, Optional<Image> after) {
        work.charge(1);
        jdbc.update("delete from scope_join_key where generation=? and source_id=?", generation, id);
        if (after.isEmpty() || !work.matches(List.of(relation.source()), after.get())) return;
        Image image = after.get();
        String key = value(image.index(relation.sourceIndex()));
        if (key == null) return;
        var projection = new Image(id, image.address(), JSON.createObjectNode(), image.indexes());
        jdbc.update("insert into scope_join_key(generation,bucket,source_id,join_value,source_image) values(?,?,?,?,?)",
                generation, digest(key), id, key, JSON.writeValueAsString(projection));
    }

    /** Returns the stored form of a source, without its body. */
    Image projection(String id) {
        work.charge(1);
        return JSON.readValue(jdbc.queryForObject("""
                select source_image from scope_join_key where generation=? and source_id=?
                """, String.class, generation, id), Image.class);
    }

    /** Updates the stored key of a target and returns the sources that the change affects. */
    Set<String> targetsChanged(Change target, boolean expand) {
        var before = target.before();
        var after = target.after();
        String oldKey = before.map(i -> targetKey(i.address(), i)).orElse(null);
        String newKey = after.map(i -> targetKey(i.address(), i)).orElse(null);
        if (Objects.equals(oldKey, newKey)) return Set.of();
        var affected = new HashSet<String>();
        if (oldKey != null) {
            Image image = before.orElseThrow();
            if (expand) affected.addAll(sources(image.address(), image));
            jdbc.update("delete from scope_witness where generation=? and target_id=?", generation, image.id());
        }
        if (newKey != null) {
            Image image = after.orElseThrow();
            jdbc.update("insert into scope_witness(generation,bucket,target_id,join_value) values(?,?,?,?)",
                    generation, digest(newKey), image.id(), newKey);
            if (expand) affected.addAll(sources(image.address(), image));
        }
        return affected;
    }

    /** Returns whether a source refers to a current target. */
    boolean member(String id) {
        work.charge(1);
        var keys = jdbc.queryForList("select join_value from scope_join_key where generation=? and source_id=?",
                String.class, generation, id);
        if (keys.isEmpty()) return false;
        String key = keys.getFirst();
        // Fast path stops at the first witness. A collision cannot force an unbounded scan.
        var matches = jdbc.queryForList("""
                select join_value from scope_witness where generation=? and bucket=? limit 1
                """, String.class, generation, digest(key));
        if (matches.isEmpty()) return false;
        if (matches.getFirst().equals(key)) return true;
        var bucket = jdbc.queryForList("""
                select join_value from scope_witness where generation=? and bucket=? limit ?
                """, String.class, generation, digest(key), work.probe());
        work.charge(bucket.size());
        return bucket.contains(key);
    }
}
