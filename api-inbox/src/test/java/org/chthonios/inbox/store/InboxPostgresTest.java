package org.chthonios.inbox.store;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.chthonios.core.model.inbox.Notification;
import org.chthonios.inbox.conf.InboxDatabase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.lang.ProcessBuilder.Redirect;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class InboxPostgresTest {
    @TempDir static Path binaries;

    private static EmbeddedPostgres.Builder database(Path temp) {
        return EmbeddedPostgres.builder()
                .setOverrideWorkingDirectory(binaries.toFile())
                .setDataDirectory(temp.resolve("data"))
                .setServerConfig("listen_addresses", "127.0.0.1")
                .setServerConfig("unix_socket_directories", "");
    }

    @Test
    void createOnDeliveryAndRollback(@TempDir Path temp) throws Exception {
        try (var postgres = database(temp)
                .setServerConfig("log_min_error_statement", "panic")
                .setServerConfig("log_min_messages", "fatal")
                .start()) {
            InboxStoreTest.verifyStore(postgres.getPostgresDatabase());
        }
    }

    @Test
    void concurrentCreationDoesNotLogRecipient(@TempDir Path temp) throws Exception {
        Path diagnostics = temp.resolve("postgres.log");
        var output = Redirect.appendTo(diagnostics.toFile());
        try (var postgres = database(temp).setErrorRedirector(output).setOutputRedirector(output).start();
             var pool = Executors.newSingleThreadExecutor()) {
            var ds = postgres.getPostgresDatabase();
            new InboxDatabase().inboxFlyway(ds);
            var jdbc = new JdbcTemplate(ds);
            var store = new InboxStore(jdbc, Clock.systemUTC());
            var key = new InboxKey("private-realm", InboxKey.Kind.PERSONAL, "private-recipient");
            var value = new Notification("hello", null, null);
            var expiry = Instant.now().plusSeconds(60);
            var tx = new TransactionTemplate(new JdbcTransactionManager(ds));
            var second = tx.execute(status -> {
                store.insert(key, value, "verified", expiry);
                var waiting = pool.submit(() -> store.insert(key, value, "verified", expiry));
                // Keep the first insert uncommitted until the second has reached the uniqueness check.
                awaitBlockedWriter(jdbc);
                return waiting;
            });
            second.get(10, TimeUnit.SECONDS);
            assertEquals(List.of(1L, 2L), jdbc.queryForList("select seq from inbox_event order by seq", Long.class));
            InboxStoreTest.assertConsistentHistory(jdbc);
        }
        String log = Files.readString(diagnostics);
        assertTrue(log.contains("ready to accept connections"));
        assertFalse(log.contains("private-recipient"));
        assertFalse(log.contains("private-realm"));
        assertFalse(log.contains("duplicate key"));
    }

    private static void awaitBlockedWriter(JdbcTemplate jdbc) {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!jdbc.queryForObject("""
                select exists(select 1 from pg_locks where locktype='transactionid' and not granted)
                """, Boolean.class)) {
            if (System.nanoTime() > end) fail("Second writer did not contend for the inbox");
            java.util.concurrent.locks.LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
        }
    }
}
