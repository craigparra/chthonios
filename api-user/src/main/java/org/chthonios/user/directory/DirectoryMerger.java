package org.chthonios.user.directory;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Metrics;
import org.chthonios.user.spi.DirectoryScan;
import org.chthonios.user.spi.SourceGroup;
import org.chthonios.user.spi.SourcePrincipal;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.SequencedMap;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Merges a realm's scans in precedence order. The first scan that knows a subject or group supplies it; later scans
 * only add subjects and groups no earlier scan knows. Subjects and group names compare case-insensitively.
 */
@Component
public class DirectoryMerger {
    static final String AMBIGUOUS_METRIC = "chthonios.user.directory.ambiguous";

    private final Counter ambiguous;
    private final Clock clock;

    /** Creates the merger with the application's metrics. */
    @Autowired
    public DirectoryMerger(ObjectProvider<MeterRegistry> registry) {
        this(registry.getIfAvailable(() -> Metrics.globalRegistry), Clock.systemUTC());
    }

    /** Creates the merger. It counts subjects left out because one source returned them twice. */
    public DirectoryMerger(MeterRegistry registry, Clock clock) {
        this.ambiguous = Counter.builder(AMBIGUOUS_METRIC)
                .description("Subjects left out of a directory snapshot because one source returned them twice")
                .register(registry);
        this.clock = clock;
    }

    /** How subjects compare everywhere: the snapshot, the index and the link store. */
    public static String key(String subject) {
        return subject.toLowerCase(Locale.ROOT);
    }

    /** Merges scans keyed by source instance name, in precedence order. */
    public DirectorySnapshot merge(SequencedMap<String, DirectoryScan> ordered) {
        var takenAt = clock.instant();
        // Keyed case-insensitively; the value keeps the supplying source's spelling.
        var principals = new LinkedHashMap<String, SourcePrincipal>();
        var suppliers = new HashMap<String, String>();
        var blocked = new HashSet<String>();
        var groups = new LinkedHashMap<String, SourceGroup>();
        for (var entry : ordered.entrySet()) {
            var scan = entry.getValue();
            var counts = scan.principals().stream()
                    .collect(Collectors.groupingBy(p -> key(p.subject()), Collectors.counting()));
            for (var principal : scan.principals()) {
                var key = key(principal.subject());
                if (principals.containsKey(key) || blocked.contains(key)) continue;
                if (counts.get(key) > 1) {
                    // Ambiguous: leave it out rather than pick one, and never let a later source fill it.
                    blocked.add(key);
                    ambiguous.increment();
                    continue;
                }
                principals.put(key, principal);
                suppliers.put(key, entry.getKey());
            }
            for (var group : scan.groups()) groups.putIfAbsent(key(group.name()), group);
        }
        var spelling = new HashMap<String, String>();
        principals.forEach((key, principal) -> spelling.put(key, principal.subject()));
        var bySubject = new HashMap<String, SourcePrincipal>();
        principals.forEach((key, p) -> bySubject.put(key, withManager(p, resolve(p.manager(), spelling))));
        var byName = new HashMap<String, SourceGroup>();
        groups.values().forEach(g -> byName.put(g.name(), new SourceGroup(g.name(), g.mail(), resolve(g.members(), spelling))));
        return new DirectorySnapshot(bySubject, byName, takenAt, suppliers);
    }

    private static String resolve(String subject, Map<String, String> spelling) {
        return subject == null ? null : spelling.getOrDefault(key(subject), subject);
    }

    private static Set<String> resolve(Set<String> members, Map<String, String> spelling) {
        return members.stream().map(member -> resolve(member, spelling)).collect(Collectors.toSet());
    }

    private static SourcePrincipal withManager(SourcePrincipal p, String manager) {
        if (Objects.equals(manager, p.manager())) return p;
        return new SourcePrincipal(p.subject(), p.anchor(), p.kind(), p.displayName(), p.email(), p.title(),
                p.department(), p.division(), p.company(), p.location(), p.phone(), p.mobile(), manager);
    }
}
