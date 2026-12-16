package org.chthonios.iac.service.scope;

import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.iac.conf.ScopeConfiguration;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.transaction.IllegalTransactionStateException;
import static org.chthonios.core.bus.Headers.IAM_AUTH_SUBJECT;
import static org.junit.jupiter.api.Assertions.*;

class ScopeCoordinatorTest {
    static List<String> engines() { return ScopeDatabase.engines(); }
    final Address address = new Address(new TypeKey("iac.chthonios.org/v1","ResourceScope"), "", "orders");
    final String original = "reviewed";
    final Request request = new Request("op", "create", address, Optional.of(original), false);
    ScopeDatabase db;
    ScopeCoordinator coordinator;
    ScopeFences fences;

    ScopeDatabase setup(String engine) {
        db = new ScopeDatabase(engine, false);
        fences = new ScopeFences(db.jdbc, db.readiness);
        db.tx.executeWithoutResult(status -> db.readiness.initialize());
        var trust = new IndexTrust();
        db.jdbc.update("update scope_runtime set producer_version=?, aliases_ready=true", trust.fingerprint());
        coordinator = new ScopeCoordinator(new ScopeConfiguration().scopeTransaction(db.jdbc.getDataSource()),
                new ScopeStore(db.jdbc), 3, fences, trust);
        db.jdbc.execute("create table attempts (id varchar(100) primary key)");
        return db;
    }

    int committedRows() { return db.jdbc.queryForObject("select count(*) from attempts", Integer.class); }
    int committedOperationCount() { return committedRows(); }
    int insert() { return db.jdbc.update("insert into attempts values (?)", coordinator.current().request().operationId()); }

    @ParameterizedTest @MethodSource("engines")
    void nestedRollback(String engine) {
        try (var ignored = setup(engine)) {
            Executable checkedFailure = () -> coordinator.run(request, () -> {
                var outer = coordinator.current();
                insert();
                return coordinator.run(request, () -> {
                    var nested = coordinator.current();
                    assertSame(outer, nested);
                    throw new IOException();
                });
            });
            assertThrows(IOException.class, checkedFailure);
            assertEquals(0, committedRows());
            assertThrows(IllegalStateException.class, coordinator::current);
            db.tx.executeWithoutResult(status -> assertThrows(IllegalTransactionStateException.class,
                    () -> coordinator.run(request, this::insert)));
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void retry(String engine) throws Exception {
        try (var ignored = setup(engine)) {
            var observedTokens = new ArrayList<String>();
            var effects = new AtomicInteger();
            var headers = ThreadLocalState.headers.get();
            String previous = headers.put(IAM_AUTH_SUBJECT, "reviewer");
            try {
                coordinator.run(request, () -> {
                    assertEquals(Connection.TRANSACTION_SERIALIZABLE,
                            db.jdbc.execute((ConnectionCallback<Integer>) Connection::getTransactionIsolation));
                    var operation = coordinator.current();
                    assertSame(request, operation.request());
                    assertEquals("reviewer", ThreadLocalState.headers.get().get(IAM_AUTH_SUBJECT));
                    observedTokens.add(operation.request().token().orElseThrow());
                    operation.defer(effects::incrementAndGet);
                    insert();
                    if (observedTokens.size() == 1) {
                        ThreadLocalState.headers.get().put(IAM_AUTH_SUBJECT, "changed");
                        throw new SQLException("serialization failure", "40001");
                    }
                    assertEquals(0, effects.get());
                    return null;
                });
            } finally {
                if (previous == null) headers.remove(IAM_AUTH_SUBJECT);
                else headers.put(IAM_AUTH_SUBJECT, previous);
            }
            assertEquals(List.of(original, original), observedTokens);
            assertEquals(1, committedOperationCount());
            assertEquals(1, effects.get());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void preview(String engine) throws Exception {
        try (var ignored = setup(engine)) {
            var preview = new Request("op","create",address, Optional.empty(), true);
            coordinator.run(preview, () -> {
                coordinator.current().defer(() -> fail("preview effect"));
                return insert();
            });
            assertEquals(0, committedRows());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void staleNegativeLookup(String engine) throws Exception {
        try (var ignored = setup(engine); var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var checked = new CountDownLatch(1);
            var observations = new ArrayList<Integer>();
            var keys = List.of("rules/orders", "rules/*");
            // Observe the reader immediately before the coordinator acquires its first fence.
            var observed = new org.springframework.jdbc.core.JdbcTemplate(db.jdbc.getDataSource()) {
                @Override public int update(String sql, Object... args) {
                    if (sql.startsWith("update scope_fence") && "configuration".equals(args[0])) {
                        observations.add(committedRows());
                        checked.countDown();
                    }
                    return super.update(sql, args);
                }
            };
            var readerFences = new ScopeFences(observed, db.readiness);
            var other = new ScopeCoordinator(new ScopeConfiguration().scopeTransaction(db.jdbc.getDataSource()),
                    new ScopeStore(db.jdbc), 3, readerFences, new IndexTrust());
            Future<Integer> reader = coordinator.run(request, () -> {
                fences.acquire(keys);
                insert();
                var task = threads.submit(() -> other.run(request, () -> {
                    readerFences.acquire(keys.reversed());
                    return committedRows();
                }));
                assertTrue(checked.await(5, TimeUnit.SECONDS));
                assertThrows(TimeoutException.class, () -> task.get(150, TimeUnit.MILLISECONDS));
                return task;
            });
            assertEquals(1, reader.get(5, TimeUnit.SECONDS));
            assertEquals(List.of(0, 1), observations);
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void swallowedFailureCannotReportSuccess(String engine) {
        try (var ignored = setup(engine)) {
            assertThrows(org.springframework.transaction.UnexpectedRollbackException.class,
                    () -> coordinator.run(request, () -> {
                        insert();
                        assertThrows(IOException.class, () -> coordinator.run(request, () -> { throw new IOException(); }));
                        return "success";
                    }));
            assertEquals(0, committedRows());
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void keepsHistory(String engine) throws Exception {
        try (var ignored = setup(engine)) {
            var image = new Image("1", address, tools.jackson.databind.node.JsonNodeFactory.instance.objectNode(), Map.of());
            var create = new Change("create", Optional.empty(), Optional.of(image));
            var remove = new Change("delete", Optional.of(image), Optional.empty());
            var child = new Request("child","delete",address, Optional.of("other"), false);
            coordinator.run(request, () -> {
                var operation = coordinator.current();
                operation.record(create);
                coordinator.run(child, () -> {
                    coordinator.current().record(remove);
                    return null;
                });
                assertEquals(List.of(request, child), operation.requests());
                assertEquals(List.of(create, remove), operation.changes());
                return null;
            });
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void retryBindsNestedInputs(String engine) throws Exception {
        try (var ignored = setup(engine)) {
            var child = new Request("child", "delete", address, Optional.of("A"), false);
            var changedToken = new Request("child", "delete", address, Optional.of("B"), false);
            var changedId = new Request("replacement", "delete", address, Optional.of("A"), false);
            for (var replay : List.of(Optional.of(changedToken), Optional.of(changedId), Optional.<Request>empty())) {
                assertThrows(IllegalStateException.class, () -> replayChild(child, replay));
                assertEquals(0, committedRows());
            }
            replayChild(child, Optional.of(child));
            assertEquals(1, committedRows());
        }
    }

    private void replayChild(Request child, Optional<Request> replay) throws Exception {
        var attempts = new AtomicInteger();
        coordinator.run(request, () -> {
            boolean first = attempts.incrementAndGet() == 1;
            insert();
            var nested = first ? Optional.of(child) : replay;
            if (nested.isPresent()) coordinator.run(nested.get(), () -> null);
            if (first) {
                assertEquals(List.of(request, child), coordinator.current().requests());
                throw new SQLException("serialization failure", "40001");
            }
            return null;
        });
    }
}
