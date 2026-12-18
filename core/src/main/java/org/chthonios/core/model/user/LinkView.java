package org.chthonios.core.model.user;

import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.JsonNode;

import java.time.Instant;

/**
 * A stored link as a profile shows it: never the external ID or anchors. Status is {@code verified},
 * {@code suspended} or {@code revoked}. Summary is the provider's display summary, present only while the link is
 * verified and its provider answered.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record LinkView(String instance, String method, String status, Instant verifiedAt, JsonNode summary) {
    @Override public String toString() {
        return "LinkView[instance=" + instance + ", method=" + method + ", status=" + status + "]";
    }
}
