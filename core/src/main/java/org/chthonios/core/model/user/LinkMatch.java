package org.chthonios.core.model.user;

import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.JsonNode;

/**
 * An external account that appears to belong to the principal. Never stored and never an address; the label is
 * always {@code unverified}.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record LinkMatch(String instance, String externalId, JsonNode summary, String label) {
    public static final String UNVERIFIED = "unverified";

    /** Labels every match as unverified. */
    public LinkMatch {
        label = UNVERIFIED;
    }

    /** Creates a match, which is always unverified. */
    public LinkMatch(String instance, String externalId, JsonNode summary) {
        this(instance, externalId, summary, UNVERIFIED);
    }

    @Override public String toString() { return "LinkMatch[instance=" + instance + "]"; }
}
