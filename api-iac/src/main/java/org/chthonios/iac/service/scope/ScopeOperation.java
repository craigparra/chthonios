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

    /** Returns the operation active on this thread, or null. */
    static ScopeOperation active() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            for (var sync : TransactionSynchronizationManager.getSynchronizations())
                if (sync instanceof ScopeOperation operation && operation.status != null) return operation;
        }
        return null;
    }

    /** Checks the caller's permission to publish to a destination. */
    void authorizePublication(Address address) throws Exception {
        owner.authorizePublication(this, address);
    }

    /** Returns how many publications are staged. */
    int intentCount() { return intents.size(); }
    /** Returns the delivery key of the next publication. It is the same when the transaction is retried. */
    String deliveryKey() {
        if (intents.size() == deliveryKeys.size()) deliveryKeys.add(UUID.randomUUID().toString());
        return deliveryKeys.get(intents.size());
    }

    /** Stages a publication to store with the changes. */
    void stageIntent(IntentStore store, ScopeIntent intent) {
        if (outbox != null && outbox != store) throw new IllegalStateException("Conflicting intent store");
        outbox = store;
        intents.add(intent);
    }

    /** Stores the staged publications. */
    void persistIntents() {
        if (outbox != null) outbox.persist(this,intents);
    }

    private final List<Request> requests = new ArrayList<>();
    private final List<Change> history = new ArrayList<>();
    private final List<Runnable> policyEdits = new ArrayList<>();
    private final List<Runnable> invalidations = new ArrayList<>();
    private final List<RepositoryParticipation.AfterCommit> effects = new ArrayList<>();
    private final Map<Object, Object> values = new IdentityHashMap<>();
    private final Set<TypeRevision> changedLists = EnumSet.noneOf(TypeRevision.class);
    private TransactionStatus status;
    private ConditionalCommit.Attempt condition;
    /** A change to scope configuration that waits until the operation has been checked. */
    @FunctionalInterface interface ConfigurationEdit { void run() throws Exception; }
    private final Set<Request> internal = new LinkedHashSet<>();
    private final List<ConfigurationEdit> configuration = new ArrayList<>();
    private boolean grantEdit;
    /** What an operation edits. One operation may edit only one of these. */
    enum Edit { AUTHORITY, DECLARATION }
    private Edit edit;
    private int completion = STATUS_UNKNOWN;

    /** Makes this operation conditional. */
    void condition(ConditionalCommit.Attempt attempt) { condition = attempt; }
    /** Returns the conditional state, or null when the operation is not conditional. */
    ConditionalCommit.Attempt condition() { return condition; }
    /** Returns whether this operation is conditional. */
    boolean protectedWrite() { return condition != null; }
    /** Holds a configuration change until the operation has been checked. */
    void stageConfiguration(ConfigurationEdit edit) { configuration.add(edit); }
    /** Applies the held configuration changes. */
    void applyConfiguration() throws Exception {
        for (var edit : configuration) edit.run();
    }
    // Supplemental declaration permissions (grant, selectAcrossNamespaces,
    // discovery) must never derive from this same batch's staged RBAC rows.
    // Applies even to a site's first declaration, before policy activation.
    /** Records what the operation edits. Rolls back if it already edits something else. */
    void editing(Edit next) throws InvalidBasis {
        if (edit != null && edit != next) {
            rollback();
            throw new InvalidBasis();
        }
        edit = next;
    }

    /** Records that the operation changes a grant. */
    void grantEdit() { grantEdit = true; }
    /** Returns whether the operation changes a grant. */
    boolean editsGrant() { return grantEdit; }

    ScopeOperation(ScopeCoordinator owner, ScopeStore store, Request request, List<Request> bindings, List<String> deliveryKeys) {
        this.deliveryKeys = deliveryKeys;
        this.owner = owner;
        this.store = store;
        this.bindings = bindings;
        include(request);
    }

    /** Returns whether a coordinator is running this operation. */
    boolean belongsTo(ScopeCoordinator coordinator) { return owner == coordinator && status != null; }
    /** Connects the operation to its transaction. */
    void begin(TransactionStatus status) { this.status = status; }
    /** Marks the transaction to roll back. */
    void rollback() { status.setRollbackOnly(); }
    /** Returns whether the transaction rolled back. */
    boolean rolledBack() { return completion == STATUS_ROLLED_BACK; }

    /** Returns the request that started the operation. */
    Request request() { return requests.getFirst(); }

    // Callers must reuse logical child IDs and order across attempts. Only a
    // previously unreached suffix may introduce new requests on retry.
    /** Adds a request to the operation. A retried transaction must repeat the same requests. */
    void include(Request request) {
        int index = requests.size();
        if (index < bindings.size() && !bindings.get(index).equals(request)) {
            throw new IllegalStateException("IAC request changed during retry");
        }
        requests.add(Objects.requireNonNull(request));
    }

    /** Requires a retried transaction to have repeated every request and publication. */
    void requireReplayComplete() {
        // A verified competing commit intentionally skips the entire callback.
        if (condition != null && condition.replay()) return;
        if (requests.size() < bindings.size() || intents.size() < deliveryKeys.size()) throw new IllegalStateException("Missing IAC request during retry");
    }

    /** Returns how many requests the operation has run so far. */
    int requestCount() { return requests.size(); }
    /** Returns the requests that the operation has run, in order. */
    List<Request> requests() { return List.copyOf(requests); }
    // Internal calls share their logical request's retry identity. They may
    // add a different verb or target even if the repository reports no change.
    /** Adds an action that the operation performs itself. Returns false when it was already added. */
    boolean includeInternal(Request action) { return internal.add(action); }
    /** Returns every request and internal action. */
    List<Request> actions() {
        var actions = new ArrayList<>(requests);
        actions.addAll(internal);
        return actions;
    }

    /** Locks the fences for a set of addresses. */
    void lock(Collection<Address> addresses) { store.lock(addresses); }

    // Keep both sides of every transition, including transient states and moves.
    /** Adds a captured change. */
    void record(Change change) { history.add(Objects.requireNonNull(change)); }
    /** Returns the captured changes, in order. */
    List<Change> changes() { return List.copyOf(history); }
    // Keep the original policy index visible until conditional checks finish.
    /** Holds a policy change until the operation has been checked. */
    void stagePolicy(Runnable edit) { policyEdits.add(edit); }
    /** Applies the held policy changes. */
    void applyPolicies() { policyEdits.forEach(Runnable::run); }

    /** Returns the values held for reuse by {@link OperationValues}. */
    Map<Object, Object> values() { return values; }

    /** Records that the operation changes a list. Returns false if it was already recorded. */
    boolean changeList(TypeRevision list) { return changedLists.add(list); }
    /** Returns whether the operation has changed a list. */
    boolean changes(TypeRevision list) { return changedLists.contains(list); }

    /** Adds a cache invalidation to run after the commit. */
    void invalidate(Runnable callback) { invalidations.add(Objects.requireNonNull(callback)); }
    /** Adds work to run after the commit. */
    void defer(RepositoryParticipation.AfterCommit effect) { effects.add(Objects.requireNonNull(effect)); }

    @Override public void afterCompletion(int result) {
        completion = result;
        status = null;
        values.clear();
        if (result != STATUS_COMMITTED) {
            invalidations.clear();
            effects.clear();
        }
    }

    /** Runs the cache invalidations and then the deferred work, only if the transaction committed. */
    void publish() throws Exception {
        if (completion != STATUS_COMMITTED) return;
        // Failure of a transport must never prevent a later RBAC invalidation.
        invalidations.forEach(Runnable::run);
        for (var effect : effects) effect.run();
    }
}
