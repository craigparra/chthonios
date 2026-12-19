package org.chthonios.user.directory;

import org.chthonios.core.model.user.DirectoryFacets;
import org.chthonios.core.model.user.DirectoryPage;
import org.chthonios.core.model.user.OrgNode;
import org.chthonios.core.model.user.UserCard;
import org.chthonios.user.spi.PrincipalKind;
import org.chthonios.user.spi.SourcePrincipal;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

import static org.chthonios.user.directory.DirectoryMerger.key;

/**
 * Search, facets and the organisation tree over one snapshot. Only people have cards. Text search is literal,
 * case-insensitive substring matching; it never interprets patterns. Pages report the snapshot time and are never
 * stale here: the service decides staleness.
 */
public final class DirectoryIndex {
    static final int MAX_SIZE = 100;

    private static final Map<String, Function<UserCard, String>> FACETS = Map.of(
            "department", UserCard::department, "division", UserCard::division,
            "company", UserCard::company, "location", UserCard::location);

    private final DirectorySnapshot snapshot;
    /** People in subject order. */
    private final List<UserCard> cards;
    private final Map<String, UserCard> byKey = new HashMap<>();
    private final DirectoryFacets facets;
    private final Map<String, OrgNode> nodes = new HashMap<>();
    private final OrgNode forest;

    /** Builds the search index of a snapshot. Only people are included. */
    public DirectoryIndex(DirectorySnapshot snapshot) {
        this.snapshot = snapshot;
        this.cards = snapshot.principals().values().stream()
                .filter(p -> p.kind() == PrincipalKind.PERSON).map(DirectoryIndex::card)
                .sorted(Comparator.comparing((UserCard c) -> key(c.subject())).thenComparing(UserCard::subject))
                .toList();
        cards.forEach(card -> byKey.put(key(card.subject()), card));
        this.facets = new DirectoryFacets(distinct(UserCard::department), distinct(UserCard::division),
                distinct(UserCard::company), distinct(UserCard::location), snapshot.takenAt(), false);
        this.forest = new OrgNode(null, buildTree());
    }

    private static UserCard card(SourcePrincipal p) {
        return new UserCard(p.subject(), p.displayName(), p.email(), p.title(), p.department(), p.division(),
                p.company(), p.location(), p.phone(), p.mobile(), p.manager());
    }

    private List<String> distinct(Function<UserCard, String> facet) {
        return cards.stream().map(facet).filter(v -> v != null && !v.isBlank()).distinct().sorted().toList();
    }

    /** Returns the snapshot behind this index. */
    public DirectorySnapshot snapshot() { return snapshot; }

    /**
     * Matches {@code text} as a literal, case-insensitive substring of display name, email, title or subject, and
     * each facet value exactly. Page is zero-based; size is clamped to 1..100.
     */
    public DirectoryPage search(String text, Map<String, String> facets, int page, int size) {
        var needle = text == null ? "" : text.strip().toLowerCase(Locale.ROOT);
        var filters = new ArrayList<Predicate<UserCard>>();
        facets.forEach((name, value) -> {
            var facet = FACETS.get(name);
            if (facet == null) throw new IllegalArgumentException("Unknown directory facet");
            filters.add(card -> Objects.equals(facet.apply(card), value));
        });
        var matches = cards.stream()
                .filter(card -> needle.isEmpty() || matches(card, needle))
                .filter(card -> filters.stream().allMatch(filter -> filter.test(card)))
                .toList();
        int limit = Math.clamp(size, 1, MAX_SIZE);
        long from = Math.max(page, 0) * (long) limit;
        var slice = from >= matches.size() ? List.<UserCard>of()
                : matches.subList((int) from, (int) Math.min(matches.size(), from + limit));
        return new DirectoryPage(slice, matches.size(), snapshot.takenAt(), false);
    }

    private static boolean matches(UserCard card, String needle) {
        for (var field : new String[]{card.displayName(), card.email(), card.title(), card.subject()}) {
            if (field != null && field.toLowerCase(Locale.ROOT).contains(needle)) return true;
        }
        return false;
    }

    /** Returns the values that a search can filter by. */
    public DirectoryFacets facets() { return facets; }

    /**
     * The tree under {@code root}, or the whole forest under a node with no card when {@code root} is null.
     *
     * @throws NoSuchElementException if root is not a person in the snapshot
     */
    public OrgNode tree(String root) {
        if (root == null) return forest;
        var card = byKey.get(key(root));
        if (card == null) throw new NoSuchElementException("Unknown directory subject");
        return nodes.get(card.subject());
    }

    /** Returns a person's card, ignoring case. */
    public Optional<UserCard> card(String subject) {
        return subject == null ? Optional.empty() : Optional.ofNullable(byKey.get(key(subject)));
    }

    /**
     * Roots are people whose manager is not a person in the snapshot. Everyone else left unvisited sits on or below a
     * manager cycle; that cycle's first member in subject order also becomes a root, with the rest of the cycle and
     * everyone below it under them. Each person appears exactly once. Iterative so that a long management chain
     * cannot exhaust the stack.
     */
    private List<OrgNode> buildTree() {
        var reports = new LinkedHashMap<String, List<String>>();
        var managers = new HashMap<String, String>();
        var position = new HashMap<String, Integer>();
        var roots = new ArrayList<String>();
        for (var card : cards) {
            position.put(card.subject(), position.size());
            var manager = card.manager() == null ? null : byKey.get(key(card.manager()));
            if (manager == null || manager.subject().equals(card.subject())) {
                roots.add(card.subject());
            } else {
                managers.put(card.subject(), manager.subject());
                reports.computeIfAbsent(manager.subject(), m -> new ArrayList<>()).add(card.subject());
            }
        }
        var visited = new HashSet<String>();
        var order = new ArrayList<String>();
        var children = new HashMap<String, List<String>>();
        var top = new ArrayList<String>();
        for (var root : roots) visit(root, reports, visited, order, children, top);
        for (var card : cards) {
            if (visited.contains(card.subject())) continue;
            visit(cycleStart(card.subject(), managers, position), reports, visited, order, children, top);
        }
        var bySubject = new HashMap<String, UserCard>();
        cards.forEach(card -> bySubject.put(card.subject(), card));
        // A report is always ordered after its manager, so building in reverse finds every child already built.
        for (int i = order.size() - 1; i >= 0; i--) {
            var subject = order.get(i);
            nodes.put(subject, new OrgNode(bySubject.get(subject), children.get(subject).stream().map(nodes::get).toList()));
        }
        return top.stream().map(nodes::get).toList();
    }

    /** Walks up from a person not below any root until a manager repeats; returns that cycle's first member. */
    private static String cycleStart(String subject, Map<String, String> managers, Map<String, Integer> position) {
        var path = new ArrayList<String>();
        var seen = new HashSet<String>();
        var current = subject;
        while (current != null && seen.add(current)) {
            path.add(current);
            current = managers.get(current);
        }
        if (current == null) return subject; // Unreachable: a chain without a cycle ends at a visited root.
        var cycle = path.subList(path.indexOf(current), path.size());
        return cycle.stream().min(Comparator.comparing(position::get)).orElseThrow();
    }

    private static void visit(String start, Map<String, List<String>> reports, Set<String> visited,
                              List<String> order, Map<String, List<String>> children, List<String> top) {
        if (!visited.add(start)) return;
        top.add(start);
        var stack = new ArrayDeque<String>();
        stack.push(start);
        while (!stack.isEmpty()) {
            var subject = stack.pop();
            order.add(subject);
            var kept = new ArrayList<String>();
            for (var report : reports.getOrDefault(subject, List.of())) {
                if (visited.add(report)) {
                    kept.add(report);
                    stack.push(report);
                }
            }
            children.put(subject, kept);
        }
    }
}
