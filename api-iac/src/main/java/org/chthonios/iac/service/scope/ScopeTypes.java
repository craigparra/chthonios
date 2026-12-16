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
        return normalized;
    }
}

record TypeKey(String apiVersion, String kind) {}

record Address(TypeKey type, String namespace, String name) {
    Address {
        Objects.requireNonNull(type);
        namespace = ScopeTypes.namespace(namespace);
        ScopeTypes.exact(name);
    }
}

record Image(String id, Address address, JsonNode body, Map<String, JsonNode> indexes) {
    Image {
        Objects.requireNonNull(id);
        Objects.requireNonNull(address);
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
record Request(String operationId, String verb, Address target, Optional<String> token, boolean preview) {}
