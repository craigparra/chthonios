package org.chthonios.iac.service.scope;

import java.security.MessageDigest;
import java.util.HexFormat;
import org.chthonios.iac.model.core.Resource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** A scope member as the caller may see it. */
record MemberView(Address address, String revision, JsonNode body, String digest) {
    MemberView { body = body.deepCopy(); }
    /** Returns a copy of the member's body. */
    public JsonNode body() { return body.deepCopy(); }

    /** Combines the get and list forms of a resource, keeping only what both of them show. */
    static MemberView combine(ObjectMapper mapper, JsonNode get, JsonNode list) throws Exception {
        var body = intersect(mapper, get, list);
        var metadata = body.path("metadata");
        var address = new Address(new TypeKey(body.path("apiVersion").stringValue(), body.path("kind").stringValue()),
                metadata.has("namespace") ? metadata.get("namespace").stringValue() : "", metadata.path("name").stringValue());
        var revision = metadata.path("annotations").path(Resource.Annotations.REVISION);
        if (!(revision.isString() && !revision.asString().isBlank() || revision.isIntegralNumber())) throw new RestartTraversal();
        var digest = MessageDigest.getInstance("SHA-256").digest(mapper.writeValueAsBytes(body));
        return new MemberView(address, revision.asString(), body, HexFormat.of().formatHex(digest));
    }

    // Field omission combines by intersection. Never guess the meaning of a
    // replacement, or try to correlate array positions after filtering.
    private static JsonNode intersect(ObjectMapper mapper, JsonNode get, JsonNode list) throws RestartTraversal {
        if (get.equals(list)) return get;
        if (!get.isObject() || !list.isObject()) throw new RestartTraversal();
        var result = mapper.createObjectNode();
        for (String key : get.propertyNames()) {
            if (list.has(key)) result.set(key, intersect(mapper, get.get(key), list.get(key)));
        }
        return result;
    }
}
