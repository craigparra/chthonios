package org.chthonios.iac.service.scope;

import java.util.*;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.transaction.IllegalTransactionStateException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.dao.DataAccessException;
import static org.junit.jupiter.api.Assertions.*;

class ScopeStoreTest {
    static List<String> engines() { return ScopeDatabase.engines(); }
    final Address key = new Address(new TypeKey("iac.chthonios.org/v1", "ResourceScope"), "", "orders");

    Stamp create(ScopeDatabase db) {
        Stamp s = new Stamp(key, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        db.jdbc.update("insert into scope_instance(instance,api_version,kind,namespace,name,definition,revision) values(?,?,?,?,?,?,?)",
                s.instance(), key.type().apiVersion(), key.type().kind(), "", key.name(), s.definition(), s.revision());
        db.jdbc.update("insert into scope_generation(generation,instance,definition) values(?,?,?)", s.generation(),s.instance(),s.definition());
        db.jdbc.update("insert into scope_partition values (?, 'partition:all', 0)", s.generation());
        db.jdbc.update("update scope_instance set active_generation=? where instance=?", s.generation(),s.instance());
        return s;
    }

    @ParameterizedTest @MethodSource("engines")
    void lockRequiresTransactionOwnedByIac(String engine) {
        try (var db = new ScopeDatabase(engine, false); var other = new ScopeDatabase(engine, false)) {
            var store = new ScopeStore(db.jdbc);
            var stamp = create(db);
            other.tx.executeWithoutResult(status -> {
                assertEquals(stamp, store.current(key).orElseThrow());
                assertThrows(IllegalTransactionStateException.class, () -> store.lock(List.of(key)));
            });
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void cascadeIndexes(String engine) {
        try (var db = new ScopeDatabase(engine, false)) {
            assertTrue(hasIndex(db, "scope_candidate", "scope_candidate_instance", "instance"));
            assertTrue(hasIndex(db, "scope_grant", "scope_grant_downstream", "downstream"));
        }
    }

    private boolean hasIndex(ScopeDatabase db, String table, String index, String leadingColumn) {
        return db.jdbc.execute((ConnectionCallback<Boolean>) connection -> {
            var metadata = connection.getMetaData();
            String tableName = metadata.storesUpperCaseIdentifiers() ? table.toUpperCase(Locale.ROOT) : table;
            try (var rows = metadata.getIndexInfo(null, connection.getSchema(), tableName, false, false)) {
                while (rows.next()) {
                    if (index.equalsIgnoreCase(rows.getString("INDEX_NAME"))
                            && rows.getInt("ORDINAL_POSITION") == 1
                            && leadingColumn.equalsIgnoreCase(rows.getString("COLUMN_NAME"))) return true;
                }
            }
            return false;
        });
    }

    @ParameterizedTest @MethodSource("engines")
    void generationIsolation(String engine) {
        try (var db = new ScopeDatabase(engine, false)) {
            var store = new ScopeStore(db.jdbc);
            var oldStamp = create(db);
            var shadow = UUID.randomUUID();
            db.jdbc.update("insert into scope_generation(generation,instance,definition) values(?,?,?)", shadow,oldStamp.instance(),oldStamp.definition());
            db.jdbc.update("insert into scope_member values(?,?)",shadow,"private");
            assertEquals(oldStamp, store.current(key).orElseThrow());
            var hiddenShadowRows = db.jdbc.queryForList("select resource_id from scope_member where generation=?", String.class, store.current(key).orElseThrow().generation());
            assertTrue(hiddenShadowRows.isEmpty());
            db.tx.executeWithoutResult(status -> {
                store.lock(List.of(key));
                store.invalidate(oldStamp.instance());
                assertTrue(store.current(key).isEmpty());
                status.setRollbackOnly();
            });
            assertEquals(oldStamp, store.current(key).orElseThrow());
            assertTrue(db.hasInverseIndex());
        }
    }
    @ParameterizedTest @MethodSource("engines")
    void recreate(String engine) {
        try (var db = new ScopeDatabase(engine, true)) {
            var oldStamp = create(db);
            db.tx.executeWithoutResult(status -> {
                new ScopeStore(db.jdbc).invalidate(oldStamp.instance());
                db.jdbc.update("delete from scope_instance where instance=?", oldStamp.instance());
            });
            var recreated = create(db);
            assertNotEquals(oldStamp.instance(), recreated.instance());
            db.jdbc.update("insert into scope_member values(?,?)",recreated.generation(),"claim");
            assertThrows(DataAccessException.class, () -> db.jdbc.update("insert into scope_member values(?,?)",recreated.generation(),"claim"));
        }
    }
}
