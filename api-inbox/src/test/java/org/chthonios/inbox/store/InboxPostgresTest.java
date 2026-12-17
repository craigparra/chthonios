package org.chthonios.inbox.store;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

class InboxPostgresTest {
    @Test
    void createOnDeliveryAndRollback(@TempDir Path temp) throws Exception {
        try (var postgres = EmbeddedPostgres.builder()
                .setOverrideWorkingDirectory(temp.toFile())
                .setDataDirectory(temp.resolve("data"))
                .setServerConfig("listen_addresses", "127.0.0.1")
                .setServerConfig("unix_socket_directories", "")
                .setServerConfig("log_min_error_statement", "panic")
                .setServerConfig("log_min_messages", "fatal")
                .start()) {
            InboxStoreTest.verifyStore(postgres.getPostgresDatabase());
        }
    }
}
