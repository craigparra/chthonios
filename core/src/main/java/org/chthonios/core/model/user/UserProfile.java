package org.chthonios.core.model.user;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.List;

/**
 * A subject's profile. Card is null for service and privileged accounts. Links are the subject's stored links,
 * {@code unverified} the matches shown only to {@code user:profile} holders, and owner the person who owns a service
 * or privileged account. Absent link lists read as empty.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record UserProfile(String subject, String kind, UserCard card, List<String> groups,
                          List<SectionResult> sections, List<LinkView> links, List<LinkMatch> unverified,
                          LinkView owner, Instant snapshotAt, boolean stale) {
    /** Copies the lists. */
    public UserProfile {
        groups = List.copyOf(groups);
        sections = List.copyOf(sections);
        links = links == null ? List.of() : List.copyOf(links);
        unverified = unverified == null ? List.of() : List.copyOf(unverified);
    }
}
