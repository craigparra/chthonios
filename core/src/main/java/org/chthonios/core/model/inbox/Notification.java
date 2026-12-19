package org.chthonios.core.model.inbox;

import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Caller-supplied data has no authority over the verified source. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Notification(String content, String subject, JsonNode data) {
    public static final int MAX_BYTES = 64 * 1024;
    private static final JsonMapper JSON = JsonMapper.shared();

    /** Creates a notification. Refuses missing content and null characters. */
    public Notification(String content, String subject, JsonNode data) {
        if (content == null || content.isBlank()) throw new IllegalArgumentException("Missing notification content");
        // PostgreSQL text columns cannot represent U+0000. Reject before dispatching any siblings.
        if (content.indexOf('\0') >= 0 || subject != null && subject.indexOf('\0') >= 0)
            throw new IllegalArgumentException("Invalid notification text");
        this.content = content;
        this.subject = subject;
        try {
            // A deep copy alone can retain mutable POJOs embedded in the supplied tree.
            this.data = data == null ? null : JSON.readTree(JSON.writeValueAsBytes(data));
            if (JSON.writeValueAsString(this).getBytes(UTF_8).length > MAX_BYTES)
                throw new IllegalArgumentException("Notification exceeds 64 KiB");
        } catch (JacksonException invalid) {
            throw new IllegalArgumentException("Invalid notification");
        }
    }

    @Override public JsonNode data() {
        return data == null ? null : data.deepCopy();
    }

    @Override public String toString() {
        return "Notification";
    }
}
