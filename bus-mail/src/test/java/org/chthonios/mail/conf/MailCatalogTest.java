package org.chthonios.mail.conf;

import org.chthonios.core.sdk.HttpAddresses;
import org.chthonios.core.sdk.MailAddresses;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MailCatalogTest {
    private static final String PREFIX = "chthonios.adapter.mail.adapters.";
    private static final String ONE = PREFIX + "one.";
    private final MockEnvironment env = new MockEnvironment();

    @Test
    void remoteNameAndIsolation() {
        env.setActiveProfiles("standalone");
        env.setProperty("chthonios.adapter.mail.clients.one.service-name", "remote");
        env.setProperty("chthonios.adapter.mail.clients.one.sdk-uri", "direct:other");
        var addresses = new MailAddresses(env);
        var empty = new MailCatalog(env, addresses);
        assertEquals(0, empty.ordered().size());
        env.setProperty(PREFIX + "z.host", "localhost");
        env.setProperty(ONE + "host", "127.0.0.1");
        env.setProperty(ONE + "port", "587");
        env.setProperty(ONE + "starttls", "true");
        env.setProperty(ONE + "username", "user");
        env.setProperty(ONE + "password", "secret");
        env.setProperty(ONE + "from", "from@example.org");
        env.setProperty(ONE + "service-name", "local");
        env.setProperty(ONE + "route-id", "send");
        env.setProperty(ONE + "consumer-uri", "direct:local");
        var catalog = new MailCatalog(env, addresses);
        assertEquals(List.of("one", "z"), catalog.ordered().stream().map(MailProperties::name).toList());
        var one = catalog.require("one");
        assertEquals("local", one.serviceName());
        assertEquals("direct:local", one.consumerUri());
        assertEquals("send", one.routeId());
        assertEquals(587, one.port());
        assertTrue(one.starttls());
        assertEquals("user", one.username());
        assertEquals("secret", one.password());
        assertFalse(one.toString().contains("secret"));
        assertEquals("from@example.org", one.from());
        assertNull(catalog.require("z").from());
        assertEquals("direct:other", addresses.resolve("one").uri());
        assertEquals("remote", addresses.resolve("one").service());
        assertThrows(IllegalArgumentException.class, this::duplicateConsumer);
    }

    private void duplicateConsumer() {
        env.setProperty(PREFIX + "z.consumer-uri", "direct:local?block=true");
        new MailCatalog(env, new MailAddresses(env));
    }

    @Test
    void invalidSettingsFailBeforeStartup() {
        for (String setting : List.of("route-id=bad id", "route-id=other", "service-name=bad name",
                "host=bad/path", "port=0", "port=65536", "username=alone", "password=alone",
                "from=bad\rvalue", "consumer-uri=http://localhost", "unknown=value")) {
            var parts = setting.split("=", 2);
            var settings = new MockEnvironment().withProperty(ONE + "host", "localhost")
                    .withProperty(PREFIX + "other.host", "localhost")
                    .withProperty(ONE + parts[0], parts[1]);
            assertThrows(IllegalArgumentException.class, () -> new MailCatalog(settings, new MailAddresses(settings)), setting);
        }
    }

    @Test
    void httpConsumersAndLocalMailCannotOverlapInEitherStartupOrder() {
        env.setProperty(ONE + "host", "localhost");
        for (String uri : List.of("jms:queue:BATCH", "jms:queue:R", "jms:queue:Q?replyTo=HTTP",
                "jms:queue:Q?replyTo=S")) {
            env.setProperty(ONE + "consumer-uri", uri);
            for (boolean mailFirst : List.of(true, false)) {
                var http = new HttpAddresses(env);
                var mail = new MailAddresses(env, http);
                var pair = http.server("one", null, "jms:queue:HTTP?replyTo=R", "jms:queue:BATCH?replyTo=S");
                if (mailFirst) {
                    new MailCatalog(env, mail);
                    assertThrows(IllegalArgumentException.class, () -> http.validateLocalQueues(List.of(pair)), uri);
                } else {
                    http.validateLocalQueues(List.of(pair));
                    assertThrows(IllegalArgumentException.class, () -> new MailCatalog(env, mail), uri);
                }
            }
        }
    }
}
