package org.chthonios;

import org.apache.activemq.artemis.core.config.impl.ConfigurationImpl;
import org.apache.activemq.artemis.core.server.embedded.EmbeddedActiveMQ;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;

@Tag("system")
class MessagingProcessesTest {
    @ParameterizedTest
    @ValueSource(strings = {"amq", "amq-exclusive-reply-to", "http"})
    void sendAndResumeAcrossProcesses(String profile, @TempDir Path home) throws Exception {
        String broker = "tcp://127.0.0.1:" + MessagingFixture.port();
        var server = new EmbeddedActiveMQ().setConfiguration(new ConfigurationImpl().setPersistenceEnabled(false)
                .setBindingsDirectory(home.resolve("bindings").toString())
                .setJournalDirectory(home.resolve("journal").toString())
                .setPagingDirectory(home.resolve("paging").toString())
                .setLargeMessagesDirectory(home.resolve("large").toString())
                .setSecurityEnabled(false).setJMXManagementEnabled(false).addAcceptorConfiguration("local", broker));
        server.start();
        try (var fixture = new MessagingFixture(home, MessagingFixture.certificate(home));
             var services = new MessagingServices(home);
             var caller = fixture.issuer(profile, broker)) {
            services.start(fixture, profile, broker);
            fixture.exercise(caller);
        } finally {
            server.stop();
        }
    }
}
