package org.chthonios.user.spi.link;

import tools.jackson.databind.JsonNode;

import java.util.Objects;

/** An external account that appears to belong to a principal, with a display summary. */
public record LinkCandidate(String externalId, JsonNode summary) {
    /** Requires an external ID and a summary. */
    public LinkCandidate {
        Objects.requireNonNull(externalId, "externalId");
        Objects.requireNonNull(summary, "summary");
    }

    @Override public String toString() { return "LinkCandidate"; }
}
