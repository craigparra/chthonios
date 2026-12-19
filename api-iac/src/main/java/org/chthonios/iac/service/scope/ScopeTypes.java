package org.chthonios.iac.service.scope;

import org.chthonios.iac.model.core.Namespace;
import tools.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.*;

/** The keys and values that scope code shares. */
final class ScopeTypes {
    private ScopeTypes() {}

    /** Throws {@link IllegalArgumentException} when a condition is false. */
    static void require(boolean condition, String message) {
        if (!condition) throw new IllegalArgumentException(message);
    }

    /** Requires a name that is not blank and has no wildcard. */
    static void exact(String value) {
        require(value != null && !value.isBlank() && !value.contains("*"), "Expected exact nonempty name");
    }

    /** Returns a namespace in its stored lower-case form. Refuses a wildcard. */
    static String namespace(String value) {
        var normalized = Namespace.sqlise(value);
        if (!normalized.isEmpty()) exact(normalized);
        return normalized.toLowerCase(Locale.ROOT);
    }
}

// Preserve the kind spelling needed for registry lookups while matching IAC's
// qualified SQL identity (exact API version and lowercase kind).
/** An API version and kind. */
record TypeKey(String apiVersion, String kind) {
    /** Returns the kind in lower case. */
    String kindKey() { return kind == null ? null : kind.toLowerCase(Locale.ROOT); }

    @Override public boolean equals(Object other) {
        return other instanceof TypeKey key && Objects.equals(apiVersion, key.apiVersion)
                && Objects.equals(kindKey(), key.kindKey());
    }

    @Override public int hashCode() { return Objects.hash(apiVersion, kindKey()); }
}

// SQL identity only. Keep display spellings in Image.body for evidence and sensitivity.
/** The type, namespace and name of a resource. */
record Address(TypeKey type, String namespace, String name) {
    Address {
        Objects.requireNonNull(type);
        namespace = ScopeTypes.namespace(namespace);
        if (!"".equals(name)) ScopeTypes.exact(name);
        name = name.toLowerCase(Locale.ROOT);
    }
}

/** A resource as scopes read it: its address, body and index values. */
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

    /** Returns a copy of the body. */
    public JsonNode body() { return body.deepCopy(); }
    /** Returns a copy of the index values. */
    public Map<String, JsonNode> indexes() { return copy(indexes); }

    /** Returns a copy of an index value. Fails when the index was not evaluated. */
    JsonNode index(String key) {
        ScopeTypes.require(indexes.containsKey(key), "Missing index result: " + key);
        return indexes.get(key).deepCopy();
    }

    /** Returns a copy of a label or annotation, or null. */
    JsonNode metadata(String field, String key) {
        var value = body.path("metadata").path(field).get(key);
        return value == null ? null : value.deepCopy();
    }
}

/** A change to one resource, with its state before and after. */
record Change(String verb, Optional<Image> before, Optional<Image> after) {}
/** Identifies the state of a scope: its definition, generation and revision. */
record Stamp(Address scope, UUID instance, UUID definition, UUID generation, UUID revision) {}
/** A token for the observed state of some scopes, valid until it expires. */
record Basis(String token, List<Stamp> entries, Instant expiresAt) {
    Basis { entries = List.copyOf(entries); }
}
// A collection request uses an empty target name. Null is reserved for a
// heterogeneous batch with no single type. Neither grants access to its children.
/** One requested action, its target, and the basis it presents. */
record Request(String operationId, String verb, Address target, Optional<String> token, boolean preview) {}
