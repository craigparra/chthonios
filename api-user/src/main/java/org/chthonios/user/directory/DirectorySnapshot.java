package org.chthonios.user.directory;

import org.chthonios.user.spi.SourceGroup;
import org.chthonios.user.spi.SourcePrincipal;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * One realm's merged directory at {@code takenAt}. Principals are keyed by subject and groups by name, each in the
 * spelling of the source that supplied it. Managers and group members are already resolved to those spellings.
 * Plain data so that it serialises into the shared cache.
 */
public record DirectorySnapshot(Map<String, SourcePrincipal> principals, Map<String, SourceGroup> groups,
                                Instant takenAt) {
    public DirectorySnapshot {
        principals = Map.copyOf(principals);
        groups = Map.copyOf(groups);
        Objects.requireNonNull(takenAt, "takenAt");
    }

    /** Names of the groups that list the subject as a member, sorted. */
    public List<String> groupsOf(String subject) {
        return groups.values().stream().filter(group -> group.members().contains(subject))
                .map(SourceGroup::name).sorted().toList();
    }

    @Override public String toString() { return "DirectorySnapshot"; }
}
