package org.chthonios.core.model.user;

import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.JsonNode;

/**
 * Outcome of one profile section: status is ok, failed or unknown. Error is a short reason, never a raw exception.
 * Body is what an ok section produced, and is otherwise absent.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SectionResult(String name, String status, String error, JsonNode body) {
    /** Creates a result without data. */
    public SectionResult(String name, String status, String error) {
        this(name, status, error, null);
    }

    @Override public String toString() {
        return "SectionResult[name=" + name + ", status=" + status + ", error=" + error + "]";
    }
}
