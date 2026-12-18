package org.chthonios.user.directory;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.chthonios.user.spi.DirectoryScan;
import org.chthonios.user.spi.PrincipalKind;
import org.chthonios.user.spi.SourceGroup;
import org.chthonios.user.spi.SourcePrincipal;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class DirectoryMergerTest {

    static SourcePrincipal person(String subject, String title, String manager) {
        return new SourcePrincipal(subject, "anchor:" + subject, PrincipalKind.PERSON, subject, null, title,
                null, null, null, null, null, null, manager);
    }

    @Test
    void firstKnowerWins() {
        var registry = new SimpleMeterRegistry();
        var now = Instant.parse("2026-12-18T00:00:00Z");
        var merger = new DirectoryMerger(registry, Clock.fixed(now, ZoneOffset.UTC));
        var corp = new DirectoryScan(
                List.of(person("alice", "Engineer", null), person("Bob", null, null), person("bob", null, null),
                        person("carol", null, "ALICE")),
                List.of(new SourceGroup("eng", "eng@corp.test", Set.of("Alice", "carol"))));
        var guests = new DirectoryScan(
                List.of(person("alice", "Manager", null), person("Alice", "Manager", null),
                        person("guest1", null, null), person("BOB", null, null), person("Dave", null, null)),
                List.of(new SourceGroup("ENG", "other@guests.test", Set.of("guest1")),
                        new SourceGroup("guests", null, Set.of("guest1"))));

        var scans = new LinkedHashMap<String, DirectoryScan>();
        scans.put("corp", corp);
        scans.put("guests", guests);
        var snap = merger.merge(scans);

        assertEquals("Engineer", snap.principals().get("alice").title());
        assertTrue(snap.principals().containsKey("guest1"));
        assertFalse(snap.principals().containsKey("bob"));
        assertFalse(snap.principals().containsKey("Bob"));
        // A later source cannot fill a subject an earlier source found ambiguous.
        assertFalse(snap.principals().containsKey("BOB"));
        // The later source's own duplicate of a known subject is not a new ambiguity.
        assertEquals(1.0, registry.counter(DirectoryMerger.AMBIGUOUS_METRIC).count());
        // Keyed as the index keys subjects; each principal keeps its source's spelling.
        assertEquals(Set.of("alice", "guest1", "carol", "dave"), snap.principals().keySet());
        assertEquals("Dave", snap.principal("DAVE").orElseThrow().subject());
        assertTrue(snap.principal("bob").isEmpty());
        // References are resolved to the snapshot's own spelling of each subject.
        assertEquals("alice", snap.principals().get("carol").manager());
        assertEquals(List.of("eng"), snap.groupsOf("alice"));
        assertEquals("eng@corp.test", snap.groups().get("eng").mail());
        assertEquals(List.of("guests"), snap.groupsOf("guest1"));
        assertEquals(now, snap.takenAt());
        // Each principal records the source that supplied it, so anchors from different sources never collide.
        assertEquals("corp", snap.sourceOf("ALICE"));
        assertEquals("guests", snap.sourceOf("dave"));
        assertNull(snap.sourceOf("bob"));
    }
}
