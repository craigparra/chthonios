package org.chthonios.core.model.user;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.List;

/** A subject's profile. Card is null for service and privileged accounts. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record UserProfile(String subject, String kind, UserCard card, List<String> groups,
                          List<SectionResult> sections, Instant snapshotAt, boolean stale) {
    public UserProfile {
        groups = List.copyOf(groups);
        sections = List.copyOf(sections);
    }
}
