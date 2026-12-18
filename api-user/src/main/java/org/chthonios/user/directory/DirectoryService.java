package org.chthonios.user.directory;

import org.chthonios.core.model.user.DirectoryFacets;
import org.chthonios.core.model.user.DirectoryPage;
import org.chthonios.core.model.user.OrgNode;
import org.chthonios.core.model.user.UserCard;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Directory queries against a realm's current snapshot. Results carry the snapshot time and are marked stale when
 * the snapshot is older than the TTL. A realm with no snapshot yet answers empty and stale. Callers confine each
 * query to the caller's realm.
 */
@Service
public class DirectoryService {
    private final SnapshotStore store;
    private final Map<String, DirectoryIndex> indexes = new ConcurrentHashMap<>();

    public DirectoryService(SnapshotStore store) {
        this.store = store;
    }

    public DirectoryPage search(String realm, String text, Map<String, String> facets, int page, int size) {
        var index = index(realm);
        if (index.isEmpty()) return new DirectoryPage(List.of(), 0, null, true);
        var result = index.get().search(text, facets, page, size);
        return new DirectoryPage(result.cards(), result.total(), result.snapshotAt(), stale(index.get()));
    }

    public DirectoryFacets facets(String realm) {
        var index = index(realm);
        if (index.isEmpty()) return new DirectoryFacets(List.of(), List.of(), List.of(), List.of(), null, true);
        var f = index.get().facets();
        return new DirectoryFacets(f.departments(), f.divisions(), f.companies(), f.locations(), f.snapshotAt(),
                stale(index.get()));
    }

    /**
     * The tree under {@code root}, or every tree under a node with no card when root is null.
     *
     * @throws NoSuchElementException if root is not a person in the realm's snapshot
     */
    public OrgNode tree(String realm, String root) {
        var index = index(realm);
        if (index.isEmpty()) {
            if (root == null) return new OrgNode(null, List.of());
            throw new NoSuchElementException("Unknown directory subject");
        }
        return index.get().tree(root);
    }

    public Optional<UserCard> card(String realm, String subject) {
        return index(realm).flatMap(index -> index.card(subject));
    }

    public Optional<DirectorySnapshot> snapshot(String realm) {
        return store.current(realm);
    }

    public boolean stale(String realm) {
        return store.stale(store.current(realm).orElse(null));
    }

    /** Whether the snapshot, read earlier from this service, is stale. */
    public boolean stale(DirectorySnapshot snapshot) {
        return store.stale(snapshot);
    }

    private boolean stale(DirectoryIndex index) {
        return store.stale(index.snapshot());
    }

    private Optional<DirectoryIndex> index(String realm) {
        return store.current(realm).map(snapshot -> indexes.compute(realm, (r, index) ->
                index != null && index.snapshot() == snapshot ? index : new DirectoryIndex(snapshot)));
    }
}
