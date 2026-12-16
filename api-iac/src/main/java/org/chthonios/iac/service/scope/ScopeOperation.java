package org.chthonios.iac.service.scope;

import java.util.*;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionSynchronization;

/** One attempt. Spring suspends its synchronizations when suspending a transaction. */
final class ScopeOperation implements TransactionSynchronization {
    private final ScopeCoordinator owner;
    private final ScopeStore store;
    private final List<Request> requests = new ArrayList<>();
    private final List<Change> history = new ArrayList<>();
    private final List<Runnable> effects = new ArrayList<>();
    private TransactionStatus status;
    private int completion = STATUS_UNKNOWN;

    ScopeOperation(ScopeCoordinator owner, ScopeStore store, Request request) {
        this.owner = owner;
        this.store = store;
        include(request);
    }

    boolean belongsTo(ScopeCoordinator coordinator) { return owner == coordinator && status != null; }
    void begin(TransactionStatus status) { this.status = status; }
    void rollback() { status.setRollbackOnly(); }
    boolean rolledBack() { return completion == STATUS_ROLLED_BACK; }

    Request request() { return requests.getFirst(); }
    void include(Request request) { requests.add(Objects.requireNonNull(request)); }
    List<Request> requests() { return List.copyOf(requests); }
    void lock(Collection<Address> addresses) { store.lock(addresses); }

    // Keep both sides of every transition, including transient states and moves.
    void record(Change change) { history.add(Objects.requireNonNull(change)); }
    List<Change> changes() { return List.copyOf(history); }
    void defer(Runnable effect) { effects.add(Objects.requireNonNull(effect)); }

    @Override public void afterCompletion(int result) {
        completion = result;
        status = null;
        if (result != STATUS_COMMITTED) effects.clear();
    }

    void publish() {
        if (completion == STATUS_COMMITTED) effects.forEach(Runnable::run);
    }
}
