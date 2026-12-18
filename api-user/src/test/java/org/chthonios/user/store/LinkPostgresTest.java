package org.chthonios.user.store;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.ProcessBuilder.Redirect;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LinkPostgresTest {
    @TempDir static Path binaries;

    @Test
    void uniqueAndAudited(@TempDir Path temp) throws Exception {
        Path diagnostics = temp.resolve("postgres.log");
        var output = Redirect.appendTo(diagnostics.toFile());
        try (var postgres = EmbeddedPostgres.builder()
                .setOverrideWorkingDirectory(binaries.toFile())
                .setDataDirectory(temp.resolve("data"))
                .setServerConfig("listen_addresses", "127.0.0.1")
                .setServerConfig("unix_socket_directories", "")
                .setErrorRedirector(output).setOutputRedirector(output)
                .start()) {
            LinkStoreTest.verifyStore(postgres.getPostgresDatabase());
        }
        String log = Files.readString(diagnostics);
        assertTrue(log.contains("ready to accept connections"));
        assertFalse(log.contains("duplicate key"));
        assertFalse(log.contains("gitlab, 202"));
    }
}
