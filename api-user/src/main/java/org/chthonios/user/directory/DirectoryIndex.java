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

    public Optional<UserCard> card(String subject) {
        return subject == null ? Optional.empty() : Optional.ofNullable(byKey.get(key(subject)));
    }

    /**
     * Roots are people whose manager is not a person in the snapshot. People left unvisited sit on or under a manager
     * cycle; each starts a tree in subject order, so the first of a cycle wins. Each person appears exactly once.
     * Iterative so that a long management chain cannot exhaust the stack.
     */
    private List<OrgNode> buildTree() {
        var reports = new LinkedHashMap<String, List<String>>();
        var roots = new ArrayList<String>();
        for (var card : cards) {
            var manager = card.manager() == null ? null : byKey.get(key(card.manager()));
            if (manager == null || manager.subject().equals(card.subject())) roots.add(card.subject());
            else reports.computeIfAbsent(manager.subject(), m -> new ArrayList<>()).add(card.subject());
        }
        var starts = new ArrayList<>(roots);
        cards.forEach(card -> starts.add(card.subject()));
        var visited = new HashSet<String>();
        var order = new ArrayList<String>();
        var children = new HashMap<String, List<String>>();
        var top = new ArrayList<String>();
        for (var start : starts) {
            if (!visited.add(start)) continue;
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
        var bySubject = new HashMap<String, UserCard>();
        cards.forEach(card -> bySubject.put(card.subject(), card));
        // A report is always ordered after its manager, so building in reverse finds every child already built.
        for (int i = order.size() - 1; i >= 0; i--) {
            var subject = order.get(i);
            nodes.put(subject, new OrgNode(bySubject.get(subject), children.get(subject).stream().map(nodes::get).toList()));
        }
        return top.stream().map(nodes::get).toList();
    }
}
