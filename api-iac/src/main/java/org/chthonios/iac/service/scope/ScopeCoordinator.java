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

@Component
final class ScopeCoordinator {
    private final TransactionTemplate transaction;
    private final ScopeStore store;
    private final int attempts;
    private final ScopeFences fences;
    private final IndexTrust trust;

    ScopeCoordinator(@Qualifier("scopeTransaction") TransactionTemplate transaction, ScopeStore store,
                     @Value("${chthonios.service.iac.scope.attempts:3}") int attempts,
                     ScopeFences fences, IndexTrust trust) {
        this.transaction = transaction;
        this.store = store;
        this.fences = fences;
        this.trust = trust;
        if (attempts < 1) throw new IllegalArgumentException("Expected positive attempt count");
        this.attempts = attempts;
    }

    ScopeOperation current() {
        var operation = active();
        if (operation == null) throw new IllegalStateException("No active IAC scope operation");
        return operation;
    }

    private RepositoryParticipation participation;

    void attach(RepositoryParticipation writer) {
        if (participation != null) throw new IllegalStateException("Duplicate IAC writer");
        participation = writer;
    }

    ScopeOperation active() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            for (var sync : TransactionSynchronizationManager.getSynchronizations()) {
                if (sync instanceof ScopeOperation op && op.belongsTo(this)) return op;
            }
        }
        return null;
    }

    <T> T run(Request request, Callable<T> work) throws Exception {
        var outer = active();
        if (outer != null) {
            try {
                outer.include(request);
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
        for (int attempt = 1; ; attempt++) {
            var operation = new ScopeOperation(this, store, request, bindings);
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
                        T value = work.call();
                        operation.requireReplayComplete();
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
                    if (operation.requests().size() > bindings.size()) bindings = operation.requests();
                    continue;
                }
                if (failure instanceof CheckedFailure checked) throw (Exception) checked.getCause();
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
