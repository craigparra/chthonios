package org.chthonios.iam.realm.browser;

import com.zaxxer.hikari.HikariDataSource;
import org.chthonios.iam.realm.RealmProperties;
import org.chthonios.iam.realm.RealmProperties.Interactive;
import org.chthonios.iam.realm.RealmProperties.RealmSettings;
import org.chthonios.iam.realm.user.IamTestDatabase;
import org.chthonios.iam.realm.user.MembershipEvidence;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class SessionStoreTest {

    private final HikariDataSource db = database();
    private final JdbcTemplate jdbc = new JdbcTemplate(db);
    private final Instant start = Instant.parse("2026-01-01T00:00:00Z");

    // Optional disposable local PostgreSQL instance, with a private schema for every test.
    private static HikariDataSource database() {
        String port = System.getenv("IAM_TEST_POSTGRES_PORT");
        if (port == null) {
            return IamTestDatabase.migrated();
        }
        String schema = "sessions_" + UUID.randomUUID().toString().replace("-", "");
        var source = new HikariDataSource();
        source.setJdbcUrl("jdbc:postgresql://127.0.0.1:" + Integer.parseInt(port) + "/postgres?currentSchema=" + schema);
        source.setUsername("postgres");
        source.setPassword(System.getenv("IAM_TEST_POSTGRES_PASSWORD"));
        Flyway.configure().dataSource(source).locations("classpath:db/migration/iam/postgres")
                .schemas(schema).load().migrate();
        return source;
    }

    @AfterEach
    void close() {
        db.close();
    }

    private SessionStore at(long seconds) {
        var enabled = new Interactive(true, true, true, List.of(), true, null, null);
        var realm = new RealmSettings(null, null, null, null, null, null, null, enabled);
        var properties = new RealmProperties(null, null, null, null, Map.of("extended", realm), null);
        return new SessionStore(jdbc, Clock.fixed(start.plusSeconds(seconds), ZoneOffset.UTC), properties,
                (name, subject, version) -> new MembershipEvidence("entra", version, start.plusSeconds(2000)));
    }

    @Test
    void rotationAndTouchKeepTheSameEvidenceAcrossReplicas() {
        var evidence = new MembershipEvidence("entra", "version-a", start.plusSeconds(2000));
        var cookie = at(0).open("default", "alice", false, evidence);
        var next = at(1).rotate("default", cookie).orElseThrow();
        var session = at(300).resolve("default", next, true).orElseThrow();
        assertEquals("version-a", session.evidenceId());
        assertEquals(start.plusSeconds(2000), session.evidenceExpiresAt());
        assertTrue(at(2000).resolveById("default", session.id(), false).isEmpty());
    }

    @Test
    void bindsIndependentRealmLimitsWithoutEnablingPersistenceByDefault() {
        String prefix = "iam.realms.example.interactive.";
        var source = new MapConfigurationPropertySource(Map.of(prefix + "normal.idle", "10m",
                prefix + "normal.maximum", "1h", prefix + "remember-me", "true"));
        var settings = new Binder(source).bind("iam", RealmProperties.class).get().realms().get("example").interactive();
        assertTrue(settings.rememberMe());
        assertTrue(settings.enabled());
        assertEquals(new SessionPolicy(Duration.ofMinutes(10), Duration.ofHours(1)), settings.normal());
        assertEquals(Duration.ofDays(7), settings.remembered().maximum());
        assertFalse(Interactive.DEFAULT.rememberMe());
    }

    @Test
    void simultaneousSignOutEverywhereFromTwoDevicesRevokesEachSessionOnce() throws Exception {
        String first = at(0).open("default", "alice", false);
        String second = at(0).open("default", "alice", false);
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var logout = pool.submit(() -> {
                barrier.await();
                return at(1).revoke("default", first, true);
            });
            barrier.await();
            assertEquals(2, at(1).revoke("default", second, true) + logout.get());
        }
    }

    @Test
    void cleanupSkipsTheExpiredSessionAlreadyLockedBySignOutEverywhere() {
        at(0).open("default", "alice", false);
        at(0).open("default", "alice", false);
        String live = at(1).open("default", "alice", false);
        var sessions = at(1800);
        try (var pool = Executors.newSingleThreadExecutor()) {
            // Pause logout after it locks the first expired ID. Cleanup must finish before logout continues.
            new TransactionTemplate(new JdbcTransactionManager(db)).executeWithoutResult(status -> {
                jdbc.queryForObject("""
                        select id from browser_sessions where id = (
                            select min(id) from browser_sessions where idle_expires <= ?
                        ) for update
                        """, String.class, start.plusSeconds(1800).toEpochMilli());
                var cleanup = pool.submit(sessions::cleanup);
                assertEquals(1, assertDoesNotThrow(() -> cleanup.get(5, TimeUnit.SECONDS)));
                assertEquals(2, sessions.revoke("default", live, true));
            });
            assertTrue(sessions.resolve("default", live, false).isEmpty());
        }
    }

    @Test
    void idleNeverSlidesAbsoluteExpiry() {
        var normal = Interactive.DEFAULT.normal();
        var remembered = Interactive.DEFAULT.remembered();
        assertEquals(Duration.ofMinutes(30), normal.idle());
        assertEquals(Duration.ofHours(12), normal.maximum());
        assertEquals(Duration.ofDays(3), remembered.idle());
        assertEquals(Duration.ofDays(7), remembered.maximum());
        String handle = at(0).open("default", "alice", true);
        assertFalse(at(0).resolve("default", handle, false).orElseThrow().remembered());
        for (int i = 1; i < 48; i++) {
            var session = at(i * 900).resolve("default", handle, true).orElseThrow();
            assertEquals(start.plusSeconds(43200), session.expiresAt());
            assertFalse(session.idleExpiresAt().isAfter(session.expiresAt()));
        }
        assertTrue(at(43200).resolve("default", handle, true).isEmpty());
    }

    @Test
    void onlyAuthenticatedActivitySlidesIdleAndCleanupCannotResurrectAReference() {
        String handle = at(0).open("extended", "alice", true);
        var session = at(259199).resolve("extended", handle, false).orElseThrow();
        assertTrue(session.remembered());
        assertEquals(start.plusSeconds(604800), session.expiresAt());
        assertEquals(0, at(259199).cleanup());
        assertTrue(at(259200).resolveById("extended", session.id(), true).isEmpty());
        assertEquals(0, at(259200).revoke("extended", handle, true));
        assertEquals(1, at(259200).cleanup());
    }

    @Test
    void rotationSurvivesRestartAndKeepsInternalIdSeparateFromCookie() {
        String handle = at(0).open("default", "alice", false);
        assertEquals(32, Base64.getUrlDecoder().decode(handle).length);
        var session = at(0).resolve("default", handle, false).orElseThrow();
        assertNotEquals(handle, session.id());
        assertFalse(jdbc.queryForMap("select * from browser_sessions").containsValue(handle));
        assertTrue(at(1).resolve("extended", handle, true).isEmpty());
        assertTrue(at(1).resolve("default", session.id(), true).isEmpty());
        String replacement = at(10).rotate("default", handle).orElseThrow();
        assertTrue(at(11).rotate("default", handle).isEmpty());
        assertTrue(at(11).resolve("default", handle, true).isEmpty());
        assertEquals(session, at(11).resolve("default", replacement, false).orElseThrow());
        assertEquals(1, at(11).revokeById("default", session.id(), false));
        assertTrue(at(11).resolve("default", replacement, true).isEmpty());
    }

    @Test
    void concurrentLogoutWinsAgainstIdleTouchAndOnlyAffectsTheRealmSubject() throws Exception {
        String first = at(0).open("default", "alice", false);
        String second = at(0).open("default", "alice", false);
        String other = at(0).open("default", "bob", false);
        String elsewhere = at(0).open("extended", "alice", false);
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var touch = pool.submit(() -> {
                barrier.await();
                return at(1).resolve("default", first, true);
            });
            barrier.await();
            assertEquals(2, at(1).revoke("default", first, true));
            touch.get();
        }
        assertTrue(at(2).resolve("default", first, false).isEmpty());
        assertTrue(at(2).resolve("default", second, false).isEmpty());
        assertTrue(at(2).resolve("default", other, false).isPresent());
        assertTrue(at(2).resolve("extended", elsewhere, false).isPresent());
    }
}
