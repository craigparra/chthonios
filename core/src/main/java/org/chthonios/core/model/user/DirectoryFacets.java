package org.chthonios.core.model.user;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.List;

/** Distinct filter values in a realm's directory snapshot. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record DirectoryFacets(List<String> departments, List<String> divisions, List<String> companies,
                              List<String> locations, Instant snapshotAt, boolean stale) {
    /** Copies the values. */
    public DirectoryFacets {
        departments = List.copyOf(departments);
        divisions = List.copyOf(divisions);
        companies = List.copyOf(companies);
        locations = List.copyOf(locations);
    }
}
