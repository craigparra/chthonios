package org.chthonios;

import org.chthonios.core.sdk.HttpAddresses;
import org.chthonios.inbox.bus.InboxRoutes;
import org.chthonios.message.bus.MessageRoutes;
import org.chthonios.message.conf.MessageCatalog;
import org.chthonios.message.spi.MessageProviderFactory;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@Tag("system")
class MessagingTopologyTest {
    @TempDir Path home;

    @ParameterizedTest
    @ValueSource(strings = {"amq", "amq-exclusive-reply-to"})
    void sharedServiceConsumersFailBeforeStartingCamel(String profile) {
        var env = new MockEnvironment().withProperty("chthonios.service.replyto.suffix", "test")
                .withProperty("chthonios.service.message.queue.uri", "jms:queue:Q?concurrentConsumers=2")
                .withProperty("chthonios.service.inbox.queue.uri", "jms:queue:Q");
        env.setActiveProfiles(profile);
        var messageFirst = new HttpAddresses(env);
        new MessageRoutes(env, messageFirst, null, null);
        assertThrows(IllegalArgumentException.class, () -> new InboxRoutes(env, messageFirst, null, null, null));
        var inboxFirst = new HttpAddresses(env);
        new InboxRoutes(env, inboxFirst, null, null, null);
        assertThrows(IllegalArgumentException.class, () -> new MessageRoutes(env, inboxFirst, null, null));
    }

    @Test void emptyBundleHasInboxButNoEnabledDestinations() {
        try (var app = MessagingFixture.bundle(home, null)) {
            assertTrue(app.getBeansOfType(MessageProviderFactory.class).values().stream()
                    .anyMatch(factory -> factory.type().equals("chthonios")));
            assertTrue(app.getBean(MessageCatalog.class).transports().isEmpty());
        }
    }

    @Test void fourTransportsNoHiddenCoupling() throws Exception {
        // Select the synthetic trust store before JSSE initializes. Keep the test runner's
        // cached TLS contexts and the workstation's trust settings out of the bundle.
        var store = MessagingFixture.certificate(home);
        var builder = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Duser.home=" + home, "-Djavax.net.ssl.trustStore=" + store,
                "-Djavax.net.ssl.trustStorePassword=fixture", "-XX:TieredStopAtLevel=1",
                "-cp", System.getProperty("surefire.test.class.path"), MessagingTopologyTest.class.getName(), home.toString())
                .directory(home.toFile()).redirectErrorStream(true).redirectOutput(home.resolve("bundle.log").toFile());
        builder.environment().clear();
        var process = builder.start();
        try {
            assertTrue(process.waitFor(120, TimeUnit.SECONDS), "Bundle timed out");
            assertEquals(0, process.exitValue(), "Bundled delivery or replay failed");
            assertTrue(Files.exists(home.resolve("verified")), "Bundle exited before checking the stream");
        } finally {
            if (process.isAlive()) process.destroyForcibly().waitFor();
        }
    }

    public static void main(String[] args) throws Exception {
        var home = Path.of(args[0]);
        try (var fixture = new MessagingFixture(home, home.resolve("local.p12"));
             var app = MessagingFixture.bundle(home, fixture)) {
            fixture.exercise(app);
            Files.createFile(home.resolve("verified"));
        } finally {
            // The embedded client cache can outlive Spring. Only this fixture runs in this JVM.
            com.hazelcast.core.Hazelcast.shutdownAll();
        }
    }
}
