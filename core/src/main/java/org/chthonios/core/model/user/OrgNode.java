package org.chthonios.core.model.user;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/** A card and its direct reports. A source with no manager attribute yields a flat tree. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record OrgNode(UserCard card, List<OrgNode> reports) {
    /** Copies the reports. */
    public OrgNode {
        reports = List.copyOf(reports);
    }
}
