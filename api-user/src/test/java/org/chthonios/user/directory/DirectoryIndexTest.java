package org.chthonios.user.directory;

import org.chthonios.core.model.user.DirectoryPage;
import org.chthonios.core.model.user.OrgNode;
import org.chthonios.core.model.user.UserCard;
import org.chthonios.user.spi.PrincipalKind;
import org.chthonios.user.spi.SourcePrincipal;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class DirectoryIndexTest {

    private static SourcePrincipal principal(String subject, PrincipalKind kind, String displayName, String title,
                                             String department, String manager) {
        return new SourcePrincipal(subject, "anchor:" + subject, kind, displayName, subject + "@corp.test", title,
                department, "Division " + department, "Corp", "Sydney", null, null, manager);
    }

    private static DirectoryIndex index() {
        var principals = Stream.of(
                principal("alice", PrincipalKind.PERSON, "Alice Archer", "Engineer", "Engineering", null),
                principal("bob", PrincipalKind.PERSON, "Bob Baker", "Analyst", "Finance", "alice"),
                principal("c", PrincipalKind.PERSON, "Carl Cole", "Lead", "Engineering", "d"),
                principal("d", PrincipalKind.PERSON, "Dana Dunn", "Lead", "Finance", "c"),
                principal("e", PrincipalKind.PERSON, "Eve Ellis", "Clerk", "Finance", "ghost"),
                principal("svc-build", PrincipalKind.SERVICE, "Build svc", "svc", "Engineering", null))
                .collect(Collectors.toMap(SourcePrincipal::subject, Function.identity()));
        return new DirectoryIndex(new DirectorySnapshot(principals, Map.of(), Instant.parse("2026-12-18T00:00:00Z"),
                Map.of()));
    }

    private static List<String> subjects(DirectoryPage page) {
        return page.cards().stream().map(UserCard::subject).toList();
    }

    private static int countNodes(OrgNode node) {
        int own = node.card() == null ? 0 : 1;
        return own + node.reports().stream().mapToInt(DirectoryIndexTest::countNodes).sum();
    }

    private static List<String> reports(OrgNode node) {
        return node.reports().stream().map(report -> report.card().subject()).toList();
    }

    @Test
    void personBelowCycleHangsUnderIt() {
        var principals = Stream.of(
                principal("a", PrincipalKind.PERSON, "Ann", "Clerk", "Finance", "c"),
                principal("c", PrincipalKind.PERSON, "Cy", "Lead", "Finance", "d"),
                principal("d", PrincipalKind.PERSON, "Di", "Lead", "Finance", "c"),
                principal("z", PrincipalKind.PERSON, "Zed", "Clerk", "Finance", null))
                .collect(Collectors.toMap(SourcePrincipal::subject, Function.identity()));
        var index = new DirectoryIndex(new DirectorySnapshot(principals, Map.of(),
                Instant.parse("2026-12-18T00:00:00Z"), Map.of()));
        var forest = index.tree(null);
        assertEquals(List.of("z", "c"), reports(forest));
        assertFalse(reports(forest).contains("a"));
        assertEquals(List.of("a", "d"), reports(index.tree("c")));
        assertEquals(4, countNodes(forest));
    }

    @Test
    void searchFacetsAndTree() {
        var index = index();
        assertEquals(List.of("alice"), subjects(index.search("ali", Map.of(), 0, 25)));
        assertEquals(0, index.search("a*(b)", Map.of(), 0, 25).total());
        assertFalse(subjects(index.search("svc", Map.of(), 0, 25)).contains("svc-build"));
        assertEquals(List.of("Engineering","Finance"), index.facets().departments());
        assertEquals(5, countNodes(index.tree(null)));
        assertEquals(2, index.search("", Map.of(), 0, 2).cards().size());
        assertEquals(5, index.search("", Map.of(), 0, 500).total());

        // Case-insensitive substring over display name, email, title and subject; facets match exactly.
        assertEquals(List.of("alice"), subjects(index.search("ARCHER", Map.of(), 0, 25)));
        assertEquals(List.of("c", "d"), subjects(index.search("lead", Map.of(), 0, 25)));
        assertEquals(List.of("d"), subjects(index.search("lead", Map.of("department", "Finance"), 0, 25)));
        assertEquals(0, index.search("", Map.of("department", "finance"), 0, 25).total());
        assertThrows(IllegalArgumentException.class, () -> index.search("", Map.of("anchor", "x"), 0, 25));
        assertEquals(List.of("c", "d"), subjects(index.search("", Map.of(), 1, 2)));
        assertEquals(1, index.search("", Map.of(), 0, 0).cards().size());
        assertEquals(List.of("alice", "bob", "c", "d", "e"), subjects(index.search(null, Map.of(), -1, 500)));

        // Roots have no manager in the snapshot; the cycle starts at its first subject.
        var forest = index.tree(null);
        assertNull(forest.card());
        assertEquals(List.of("alice", "e", "c"), reports(forest));
        assertEquals(List.of("bob"), reports(index.tree("alice")));
        assertEquals(List.of("d"), reports(index.tree("c")));
        assertEquals(List.of(), reports(index.tree("d")));
        assertThrows(NoSuchElementException.class, () -> index.tree("svc-build"));
        assertThrows(NoSuchElementException.class, () -> index.tree("ghost"));

        assertEquals("Alice Archer", index.card("ALICE").orElseThrow().displayName());
        assertTrue(index.card("svc-build").isEmpty());
        assertEquals(List.of("Sydney"), index.facets().locations());
    }
}
