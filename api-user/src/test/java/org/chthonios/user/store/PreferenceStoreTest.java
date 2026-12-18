package org.chthonios.user.store;

import org.chthonios.user.conf.UserDatabase;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class PreferenceStoreTest {
    private static final Instant NOW = Instant.parse("2026-12-18T02:34:56Z");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void versionedWrites() throws Exception {
        verifyStore(new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1"));
    }

    private static JsonNode doc(String secret) {
        return JSON.readTree("{\"channel\":\"" + secret + "\"}");
    }

    static void verifyStore(DataSource ds) throws Exception {
        new UserDatabase().userFlyway(ds);
        var store = new PreferenceStore(new JdbcTemplate(ds), Clock.fixed(NOW, ZoneOffset.UTC));
        String a1 = "ldap:a1", a2 = "ldap:a2";

        assertTrue(store.read("default", "alice").isEmpty());
        assertEquals(1, store.write("default", "alice", a1, 0, doc("one")));
        assertEquals(new PreferenceStore.Stored(a1, 1, doc("one")), store.read("default", "alice").orElseThrow());
        // Subjects compare without regard to case.
        assertEquals(1, store.read("default", "ALICE").orElseThrow().version());
        // Version 0 over a row under the same anchor conflicts.
        assertThrows(VersionConflictException.class, () -> store.write("default", "alice", a1, 0, doc("two")));
        assertEquals(2, store.write("default", "Alice", a1, 1, doc("two")));
        assertThrows(VersionConflictException.class, () -> store.write("default", "alice", a1, 1, doc("stale")));
        assertThrows(VersionConflictException.class, () -> store.write("default", "alice", a1, 5, doc("ahead")));
        // A different anchor cannot update by version.
        assertThrows(VersionConflictException.class, () -> store.write("default", "alice", a2, 2, doc("other")));
        assertEquals(doc("two"), store.read("default", "alice").orElseThrow().document());
        assertEquals(1, store.write("default", "alice", a2, 0, doc("three")));
        assertEquals(new PreferenceStore.Stored(a2, 1, doc("three")), store.read("default", "alice").orElseThrow());
        assertTrue(store.read("other", "alice").isEmpty());

        // The document never appears in an exception.
        var conflict = assertThrows(VersionConflictException.class,
                () -> store.write("default", "alice", a2, 0, doc("topsecret")));
        assertFalse(String.valueOf(conflict.getMessage()).contains("topsecret"));

        var pool = Executors.newFixedThreadPool(2);
        try {
            for (long from : new long[]{0, 1}) {
                String who = "race" + from;
                if (from == 1) assertEquals(1, store.write("default", who, a1, 0, doc("base")));
                var gate = new CountDownLatch(1);
                List<Future<Object>> race = new ArrayList<>();
                for (int i = 0; i < 2; i++) {
                    int n = i;
                    race.add(pool.submit(() -> {
                        gate.await();
                        try {
                            return store.write("default", who, a1, from, doc("w" + n));
                        } catch (VersionConflictException lost) {
                            return lost;
                        }
                    }));
                }
                gate.countDown();
                int winners = 0, losers = 0;
                for (var f : race) {
                    var outcome = f.get(20, TimeUnit.SECONDS);
                    if (outcome instanceof Long) winners++;
                    else if (outcome instanceof VersionConflictException) losers++;
                }
                assertEquals(1, winners);
                assertEquals(1, losers);
                assertEquals(from + 1, store.read("default", who).orElseThrow().version());
            }
        } finally {
            pool.shutdownNow();
        }

        assertTrue(store.delete("default", "ALICE"));
        assertFalse(store.delete("default", "alice"));
        assertTrue(store.read("default", "alice").isEmpty());
        assertEquals(1, store.write("default", "alice", a1, 0, doc("again")));
    }
}
