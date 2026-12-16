package org.chthonios.iac.service.scope;

import java.util.*;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** One attempt. Spring suspends its synchronizations when suspending a transaction. */
final class ScopeOperation implements TransactionSynchronization {
    private final ScopeCoordinator owner;
    private final ScopeStore store;
    private final List<Request> bindings;
    private final List<String> deliveryKeys;
    private final List<ScopeIntent> intents = new ArrayList<>();
    private IntentStore outbox;

    static ScopeOperation active() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            for (var sync : TransactionSynchronizationManager.getSynchronizations())
                if (sync instanceof ScopeOperation operation && operation.status != null) return operation;
        }
        return null;
    }

    void authorizePublication(Address address) throws Exception {
        owner.authorizePublication(this, address);
    }

    int intentCount() { return intents.size(); }
    String deliveryKey() {
        if (intents.size() == deliveryKeys.size()) deliveryKeys.add(UUID.randomUUID().toString());
        return deliveryKeys.get(intents.size());
    }

    void stageIntent(IntentStore store, ScopeIntent intent) {
        if (outbox != null && outbox != store) throw new IllegalStateException("Conflicting intent store");
        outbox = store;
        intents.add(intent);
    }

    void persistIntents() {
        if (outbox != null) outbox.persist(this,intents);
    }

    private final List<Request> requests = new ArrayList<>();
    private final List<Change> history = new ArrayList<>();
    private final List<Runnable> policyEdits = new ArrayList<>();
    private final List<Runnable> invalidations = new ArrayList<>();
    private final List<RepositoryParticipation.AfterCommit> effects = new ArrayList<>();
    private TransactionStatus status;
    private ConditionalCommit.Attempt condition;
    @FunctionalInterface interface ConfigurationEdit { void run() throws Exception; }
    private final Set<Request> internal = new LinkedHashSet<>();
    private final List<ConfigurationEdit> configuration = new ArrayList<>();
    private boolean grantEdit;
    enum Edit { AUTHORITY, DECLARATION }
    private Edit edit;
    private int completion = STATUS_UNKNOWN;

    void condition(ConditionalCommit.Attempt attempt) { condition = attempt; }
    ConditionalCommit.Attempt condition() { return condition; }
    boolean protectedWrite() { return condition != null; }
    void stageConfiguration(ConfigurationEdit edit) { configuration.add(edit); }
    void applyConfiguration() throws Exception {
        for (var edit : configuration) edit.run();
    }
    // Supplemental declaration permissions (grant, selectAcrossNamespaces,
    // discovery) must never derive from this same batch's staged RBAC rows.
    // Applies even to a site's first declaration, before policy activation.
    void editing(Edit next) throws InvalidBasis {
        if (edit != null && edit != next) {
            rollback();
            throw new InvalidBasis();
        }
        edit = next;
    }

    void grantEdit() { grantEdit = true; }
    boolean editsGrant() { return grantEdit; }

    ScopeOperation(ScopeCoordinator owner, ScopeStore store, Request request, List<Request> bindings, List<String> deliveryKeys) {
        this.deliveryKeys = deliveryKeys;
        this.owner = owner;
        this.store = store;
        this.bindings = bindings;
        include(request);
    }

    boolean belongsTo(ScopeCoordinator coordinator) { return owner == coordinator && status != null; }
    void begin(TransactionStatus status) { this.status = status; }
    void rollback() { status.setRollbackOnly(); }
    boolean rolledBack() { return completion == STATUS_ROLLED_BACK; }

    Request request() { return requests.getFirst(); }

    // Callers must reuse logical child IDs and order across attempts. Only a
    // previously unreached suffix may introduce new requests on retry.
    void include(Request request) {
        int index = requests.size();
        if (index < bindings.size() && !bindings.get(index).equals(request)) {
            throw new IllegalStateException("IAC request changed during retry");
        }
        requests.add(Objects.requireNonNull(request));
    }

    void requireReplayComplete() {
        // A verified competing commit intentionally skips the entire callback.
        if (condition != null && condition.replay()) return;
        if (requests.size() < bindings.size() || intents.size() < deliveryKeys.size()) throw new IllegalStateException("Missing IAC request during retry");
    }

    int requestCount() { return requests.size(); }
    List<Request> requests() { return List.copyOf(requests); }
    // Internal calls share their logical request's retry identity. They may
    // add a different verb or target even if the repository reports no change.
    boolean includeInternal(Request action) { return internal.add(action); }
    List<Request> actions() {
        var actions = new ArrayList<>(requests);
        actions.addAll(internal);
        return actions;
    }

    void lock(Collection<Address> addresses) { store.lock(addresses); }

    // Keep both sides of every transition, including transient states and moves.
    void record(Change change) { history.add(Objects.requireNonNull(change)); }
    List<Change> changes() { return List.copyOf(history); }
    // Keep the original policy index visible until conditional checks finish.
    void stagePolicy(Runnable edit) { policyEdits.add(edit); }
    void applyPolicies() { policyEdits.forEach(Runnable::run); }

    void invalidate(Runnable callback) { invalidations.add(Objects.requireNonNull(callback)); }
    void defer(RepositoryParticipation.AfterCommit effect) { effects.add(Objects.requireNonNull(effect)); }

    @Override public void afterCompletion(int result) {
        completion = result;
        status = null;
        if (result != STATUS_COMMITTED) {
            invalidations.clear();
            effects.clear();
        }
    }

    void publish() throws Exception {
        if (completion != STATUS_COMMITTED) return;
        // Failure of a transport must never prevent a later RBAC invalidation.
        invalidations.forEach(Runnable::run);
        for (var effect : effects) effect.run();
    }
}
