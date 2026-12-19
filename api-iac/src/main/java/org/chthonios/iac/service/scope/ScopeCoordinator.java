package org.chthonios.iac.service.scope;

import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.Callable;
import org.chthonios.core.lang.ThreadLocalState;
import static org.chthonios.core.bus.Headers.CONTENT_TYPE;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.UnexpectedRollbackException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Runs scope operations, each in one serializable transaction that is retried on contention. */
@Component
final class ScopeCoordinator {
    private final TransactionTemplate transaction;
    private final ScopeStore store;
    private final int attempts;
    private final ScopeFences fences;
    private final IndexTrust trust;

    ScopeCoordinator(@Qualifier("scopeTransaction") TransactionTemplate transaction, ScopeStore store,
                     @Value("${chthonios.service.iac.scope.attempts:5}") int attempts,
                     ScopeFences fences, IndexTrust trust) {
        this.transaction = transaction;
        this.store = store;
        this.fences = fences;
        this.trust = trust;
        if (attempts < 1) throw new IllegalArgumentException("Expected positive attempt count");
        this.attempts = attempts;
    }

    /** Returns the active operation. Fails when there is none. */
    ScopeOperation current() {
        var operation = active();
        if (operation == null) throw new IllegalStateException("No active IAC scope operation");
        return operation;
    }

    private RepositoryParticipation participation;

    /** Connects the repository that takes part in operations. Only one may be connected. */
    void attach(RepositoryParticipation writer) {
        if (participation != null) throw new IllegalStateException("Duplicate IAC writer");
        participation = writer;
    }

    /** Returns this coordinator's active operation, or null. */
    ScopeOperation active() {
        var operation = ScopeOperation.active();
        return operation != null && operation.belongsTo(this) ? operation : null;
    }

    /** Checks the caller's permission to publish to a destination within an operation. */
    void authorizePublication(ScopeOperation operation, Address destination) throws Exception {
        var root = operation.request();
        var action = new Request(root.operationId(), "publish", destination, java.util.Optional.empty(), root.preview());
        if (operation.includeInternal(action)) participation.conditional.preflight(operation, action);
    }

    /** Runs work in an operation, joining one that is already active. */
    <T> T run(Request request, Callable<T> work) throws Exception {
        return run(request, null, work);
    }

    /**
     * Runs work in an operation. A digest of the input makes it conditional, and a conditional operation cannot be
     * nested.
     */
    <T> T run(Request request, String digest, Callable<T> work) throws Exception {
        var outer = active();
        if (outer != null) {
            try {
                if (digest != null) throw new IllegalStateException("Nested conditional operation");
                if (participation != null && request.token().isPresent() && !request.token().equals(outer.request().token()))
                    throw new InvalidBasis();
                outer.include(request);
                if (outer.protectedWrite()) participation.conditional.preflight(outer, request);
                if (request.preview()) outer.rollback();
                return work.call();
            } catch (Exception | Error e) {
                outer.rollback();
                throw e;
            }
        }
        if (TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isSynchronizationActive()) {
            throw new IllegalTransactionStateException("IAC scope coordinator requires the outer transaction");
        }

        var headers = ThreadLocalState.headers.get();
        var caller = new HashMap<>(headers);
        List<Request> bindings = List.of();
        var deliveryKeys = new java.util.ArrayList<String>();
        for (int attempt = 1; ; attempt++) {
            var operation = new ScopeOperation(this, store, request, bindings, deliveryKeys);
            T result;
            ThreadLocalState.headers.set(new HashMap<>(caller));
            try {
                result = transaction.execute(status -> {
                    if (!status.isNewTransaction()) throw new IllegalTransactionStateException("Expected new transaction");
                    operation.begin(status);
                    TransactionSynchronizationManager.registerSynchronization(operation);
                    fences.requireProducerVersion(trust.fingerprint());
                    if (request.preview()) operation.rollback();
                    try {
                        boolean protectedUse = digest != null || request.token().isPresent()
                                || participation != null && participation.configured();
                        boolean observation = switch (request.verb()) {
                            case "observe" -> request.target() == null;
                            case "enumerate" -> request.target() != null && ScopeCatalog.SCOPE.equals(request.target().type());
                            default -> false;
                        };
                        if (protectedUse || observation) fences.readiness.requireCompatibleWriters();
                        if (participation != null && protectedUse) participation.conditional.begin(operation, digest);
                        T value = work.call();
                        operation.requireReplayComplete();
                        if (operation.protectedWrite()) {
                            // Controllers cannot choose the principal for commit.
                            var reply = ThreadLocalState.headers.get();
                            ThreadLocalState.headers.set(new HashMap<>(caller));
                            try {
                                participation.conditional.check(operation);
                                operation.applyConfiguration();
                                operation.persistIntents();
                            } finally {
                                ThreadLocalState.headers.set(reply);
                            }
                        }
                        if (participation != null) participation.flush(operation);
                        operation.applyPolicies();
                        return value;
                    } catch (RuntimeException e) {
                        throw e;
                    } catch (Exception e) {
                        throw new CheckedFailure(e);
                    }
                });
                // Template controllers set this reply header in the attempt.
                // Never copy back caller identity or a rolled-back attempt.
                if (!operation.rolledBack() && ThreadLocalState.headers.get().containsKey(CONTENT_TYPE))
                    headers.put(CONTENT_TYPE, ThreadLocalState.headers.get().get(CONTENT_TYPE));
            } catch (RuntimeException failure) {
                if (attempt < attempts && operation.rolledBack() && conflict(failure)) {
                    // Leave the fence free for a competing writer or recovery
                    // page. Re-enter only after rollback, with the original input.
                    fences.readiness.retried();
                    long ceiling = 5L << Math.min(attempt - 1, 3);
                    Thread.sleep(java.util.concurrent.ThreadLocalRandom.current().nextLong(1, ceiling + 1));
                    if (operation.requests().size() > bindings.size()) bindings = operation.requests();
                    continue;
                }
                if (failure instanceof CheckedFailure checked) {
                    if (checked.getCause() instanceof InvalidBasis) fences.readiness.rejectedBasis();
                    throw (Exception) checked.getCause();
                }
                throw failure;
            } finally {
                ThreadLocalState.headers.set(headers);
            }
            // Outside both the transaction and the retry loop's exception handler.
            if (operation.rolledBack() && !request.preview()) {
                throw new UnexpectedRollbackException("Nested IAC operation required rollback");
            }
            operation.publish();
            return result;
        }
    }

    private static boolean conflict(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql) {
                return "40001".equals(sql.getSQLState()) || "40P01".equals(sql.getSQLState());
            }
        }
        return false;
    }

    private static final class CheckedFailure extends RuntimeException {
        CheckedFailure(Exception cause) { super(cause); }
    }
}
