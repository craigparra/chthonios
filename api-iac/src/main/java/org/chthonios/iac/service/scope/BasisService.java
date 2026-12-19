package org.chthonios.iac.service.scope;

import java.time.Instant;
import java.util.*;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.iac.service.ResourceAuthenticator;
import org.springframework.stereotype.Component;

/** Issues bases for observed scopes and checks them later. */
@Component
final class BasisService {
    private final ScopeCoordinator coordinator;
    private final ScopeStore store;
    private final ScopeAuthority authority;
    private final ScopeGraph graph;
    private final ScopeLimits limits;
    private final BasisRecords records;

    BasisService(ScopeCoordinator coordinator, ScopeStore store, ScopeAuthority authority, ScopeGraph graph,
                 ScopeLimits limits, BasisRecords records) {
        this.coordinator = coordinator;
        this.store = store;
        this.authority = authority;
        this.graph = graph;
        this.limits = limits;
        this.records = records;
    }

    /** Returns the context that bases are issued in. */
    BasisRecords.Context context() throws InvalidBasis { return records.context(); }

    private List<Address> canonical(Set<Address> scopes) throws InvalidBasis {
        if (scopes.size() > limits.getInput()) throw new InvalidBasis();
        try {
            return scopes.stream().map(ScopeCatalog::canonical).distinct()
                    .sorted(Comparator.comparing(Address::namespace).thenComparing(Address::name)).toList();
        } catch (IllegalArgumentException invalid) {
            throw new InvalidBasis();
        }
    }

    /** Observes scopes and issues a basis for their current state. */
    Basis acquire(Set<Address> scopes) throws Exception {
        var keys = canonical(scopes);
        if (keys.isEmpty()) throw new InvalidBasis();
        var request = new Request(UUID.randomUUID().toString(), "observe", null, Optional.empty(), false);
        return coordinator.run(request, () -> records.issue(snapshot(keys, "observe", null)));
    }

    // Verification must share the caller's transaction with the page read or conditional write.
    /** Returns the stamps of a basis that is still valid to observe. */
    List<Stamp> observe(String token) throws Exception {
        return observe(token, Set.of());
    }

    /** Returns the stamps of a basis that is still valid and covers the required scopes. */
    List<Stamp> observe(String token, Set<Address> required) throws Exception {
        return validate(token, required, null, "observe", null).entries();
    }

    /** Checks a basis for listing one scope, with the given view of the caller's permissions. */
    Basis observePage(String token, Address scope, ResourceAuthenticator view) throws Exception {
        return validate(token, Set.of(scope), null, "observe", view);
    }

    /** Checks that a basis still holds for a conditional change to the required scopes. */
    List<Stamp> verify(String token, Set<Address> required) throws Exception {
        return verify(token, required, null);
    }

    /** Checks a basis for a conditional change, comparing it with stamps that were already read. */
    List<Stamp> verify(String token, Set<Address> required, List<Stamp> echo) throws Exception {
        return verify(token, required, echo, null);
    }

    /** Checks a basis for a conditional change, with the given view of the caller's permissions. */
    List<Stamp> verify(String token, Set<Address> required, List<Stamp> echo, ResourceAuthenticator view) throws Exception {
        return validate(token, required, echo, "condition", view).entries();
    }

    private Basis validate(String token, Set<Address> required, List<Stamp> echo, String verb,
                           ResourceAuthenticator view) throws Exception {
        coordinator.current();
        Basis basis = records.load(token);
        var entries = basis.entries();
        if (entries.isEmpty() || entries.size() > limits.getInput()) throw new InvalidBasis();
        var keys = entries.stream().map(Stamp::scope).toList();
        var current = snapshot(keys, verb, view);
        if (!current.equals(entries) || !keys.containsAll(canonical(required))
                || (echo != null && !entries.equals(echo)) || !Instant.now().isBefore(basis.expiresAt()))
            throw new InvalidBasis();
        return basis;
    }

    private List<Stamp> snapshot(List<Address> keys, String verb, ResourceAuthenticator view) throws Exception {
        try {
            // A page already pinned membership for its access fingerprint. Other
            // consumers share a new snapshot across all entries and dependencies.
            var current = view == null ? authority.operationView(verb) : view;
            for (Address key : keys) authority.require(key, verb, current);
        } catch (UnauthorisedAccessException denied) {
            throw new InvalidBasis();
        }
        store.lock(keys);
        var entries = new ArrayList<Stamp>();
        var ready = new HashSet<UUID>();
        for (Address key : keys) {
            Stamp stamp = store.current(key).orElseThrow(InvalidBasis::new);
            entries.add(stamp);
            // Only readiness propagates here. Upstream revisions need not invalidate a sensitive subset.
            ready.add(stamp.instance());
            for (UUID id : graph.dependencies(stamp.instance())) {
                if (ready.add(id) && store.current(authority.address(id)).isEmpty()) throw new InvalidBasis();
            }
        }
        return List.copyOf(entries);
    }
}
