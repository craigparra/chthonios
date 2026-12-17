package org.chthonios.core.model.inbox;

import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.JsonNode;

/** Caller-supplied data has no authority over the verified source. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Notification(String content, String subject, JsonNode data) {
    public Notification {
        if (content == null || content.isBlank()) throw new IllegalArgumentException("Missing notification content");
        data = data == null ? null : data.deepCopy();
    }

    @Override public JsonNode data() {
        return data == null ? null : data.deepCopy();
    }

    @Override public String toString() {
        return "Notification";
    }
}
