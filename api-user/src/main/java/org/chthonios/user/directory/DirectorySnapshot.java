package org.chthonios.user.directory;

import org.chthonios.user.spi.SourceGroup;
import org.chthonios.user.spi.SourcePrincipal;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * One realm's merged directory at {@code takenAt}. Principals are keyed by subject in lower case, as the merger and
 * the index compare subjects, and keep the spelling of the source that supplied them. Groups are keyed by name in
 * that spelling. Managers and group members are already resolved to those spellings. {@code sources} names the
 * source instance that supplied each principal, keyed as the principals are; it is null only in a snapshot cached
 * before sources were recorded, which the {@link SnapshotStore} never serves. Plain data so that it serialises into
 * the shared cache.
 */
public record DirectorySnapshot(Map<String, SourcePrincipal> principals, Map<String, SourceGroup> groups,
                                Instant takenAt, Map<String, String> sources) {
    /** Copies the contents and keys people by lower-case subject. */
    public DirectorySnapshot {
        // Keys come from the principals themselves, whatever keys a caller or an older cached snapshot used.
        principals = principals.values().stream()
                .collect(Collectors.toUnmodifiableMap(p -> DirectoryMerger.key(p.subject()), p -> p));
        groups = Map.copyOf(groups);
        Objects.requireNonNull(takenAt, "takenAt");
        if (sources != null) {
            sources = sources.entrySet().stream()
                    .collect(Collectors.toUnmodifiableMap(e -> DirectoryMerger.key(e.getKey()), Map.Entry::getValue));
        }
    }

    /** The name of the source instance that supplied the subject, or null when the snapshot does not know it. */
    public String sourceOf(String subject) {
        return subject == null || sources == null ? null : sources.get(DirectoryMerger.key(subject));
    }

    /** The principal with the subject, whatever its capitals. */
    public Optional<SourcePrincipal> principal(String subject) {
        return subject == null ? Optional.empty() : Optional.ofNullable(principals.get(DirectoryMerger.key(subject)));
    }

    /** Names of the groups that list the subject as a member, sorted. */
    public List<String> groupsOf(String subject) {
        return groups.values().stream().filter(group -> group.members().contains(subject))
                .map(SourceGroup::name).sorted().toList();
    }

    @Override public String toString() { return "DirectorySnapshot"; }
}
