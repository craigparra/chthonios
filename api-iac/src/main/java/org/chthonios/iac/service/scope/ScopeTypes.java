package org.chthonios.iac.service.scope;

import org.chthonios.iac.model.core.Namespace;
import tools.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.*;

final class ScopeTypes {
    private ScopeTypes() {}

    static void require(boolean condition, String message) {
        if (!condition) throw new IllegalArgumentException(message);
    }

    static void exact(String value) {
        require(value != null && !value.isBlank() && !value.contains("*"), "Expected exact nonempty name");
    }

    static String namespace(String value) {
        var normalized = Namespace.sqlise(value);
        if (!normalized.isEmpty()) exact(normalized);
        return normalized.toLowerCase(Locale.ROOT);
    }
}

// Preserve the kind spelling needed for registry lookups while matching IAC's
// qualified SQL identity (exact API version and lowercase kind).
record TypeKey(String apiVersion, String kind) {
    String kindKey() { return kind == null ? null : kind.toLowerCase(Locale.ROOT); }

    @Override public boolean equals(Object other) {
        return other instanceof TypeKey key && Objects.equals(apiVersion, key.apiVersion)
                && Objects.equals(kindKey(), key.kindKey());
    }

    @Override public int hashCode() { return Objects.hash(apiVersion, kindKey()); }
}

// SQL identity only. Keep display spellings in Image.body for evidence and sensitivity.
record Address(TypeKey type, String namespace, String name) {
    Address {
        Objects.requireNonNull(type);
        namespace = ScopeTypes.namespace(namespace);
        if (!"".equals(name)) ScopeTypes.exact(name);
        name = name.toLowerCase(Locale.ROOT);
    }
}

record Image(String id, Address address, JsonNode body, Map<String, JsonNode> indexes) {
    Image {
        Objects.requireNonNull(id);
        ScopeTypes.exact(address.name());
        body = body.deepCopy();
        indexes = copy(indexes);
    }

    private static Map<String, JsonNode> copy(Map<String, JsonNode> values) {
        Map<String, JsonNode> result = new HashMap<>();
        values.forEach((k, v) -> result.put(k, v.deepCopy()));
        return Map.copyOf(result);
    }

    public JsonNode body() { return body.deepCopy(); }
    public Map<String, JsonNode> indexes() { return copy(indexes); }

    JsonNode index(String key) {
        ScopeTypes.require(indexes.containsKey(key), "Missing index result: " + key);
        return indexes.get(key).deepCopy();
    }

    JsonNode metadata(String field, String key) {
        var value = body.path("metadata").path(field).get(key);
        return value == null ? null : value.deepCopy();
    }
}

record Change(String verb, Optional<Image> before, Optional<Image> after) {}
record Stamp(Address scope, UUID instance, UUID definition, UUID generation, UUID revision) {}
record Basis(String token, List<Stamp> entries, Instant expiresAt) {
    Basis { entries = List.copyOf(entries); }
}
// A collection request uses an empty target name. Null is reserved for a
// heterogeneous batch with no single type. Neither grants access to its children.
record Request(String operationId, String verb, Address target, Optional<String> token, boolean preview) {}
