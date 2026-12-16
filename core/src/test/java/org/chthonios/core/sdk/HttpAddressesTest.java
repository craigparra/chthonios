package org.chthonios.core.sdk;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.mock.env.MockEnvironment;

import java.net.URI;
import java.util.Locale;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class HttpAddressesTest {
    private static final String CLIENT = "chthonios.adapter.http.clients.gitlab.";
    private static final String REPLY = "chthonios.service.replyto.suffix";
    private final MockEnvironment env = new MockEnvironment();

    @Test
    void profilesAndOverrides() {
        assertEquals("jms:queue:PRIVILEGED.QUEUE.ADAPTER.GITLAB.REQ.V1", client().single());
        env.setActiveProfiles("http", "standalone", "unrelated");
        Locale previous = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr"));
            var local = client();
            assertEquals("direct:PRIVILEGED.QUEUE.ADAPTER.GITLAB.REQ.V1", local.single());
            assertEquals("x-chth-adapter-gitlab-operation", local.operationHeader());
        } finally {
            Locale.setDefault(previous);
        }
        env.setActiveProfiles("standalone", "http");
        env.setProperty(CLIENT + "sdk-uri", "https://peer.test/foo");
        env.setProperty(CLIENT + "service-name", "alternate");
        env.setProperty("chthonios.adapter.http.adapters.gitlab.base-url", "https://backend.test");
        var addresses = new HttpAddresses(env);
        assertTrue(addresses.httpMode());
        assertTrue(addresses.client("other").single().startsWith("http://localhost:8080/http/exchange/http?httpMethod=POST&"));
        assertEquals("alternate", client().service());
        assertEquals(client().single(), client().batch());
        assertEquals(Set.of(URI.create("http://localhost:8080/http/exchange/http"), URI.create("https://peer.test/foo")),
                addresses.clusterTargets());
        assertEquals("direct:local.BATCH", addresses.server("gitlab", null, "direct:local", null).batch());
        assertThrows(IllegalArgumentException.class, () -> addresses.server("gitlab", null, "https://peer.test", null));
    }

    @Test
    void suffixBeforeQuery() {
        env.setActiveProfiles("amq-exclusive-reply-to", "amq");
        env.setProperty(CLIENT + "sdk-uri", "jms:queue:Q?requestTimeout=20000");
        var custom = client();
        assertEquals("jms:queue:Q.BATCH?requestTimeout=20000", custom.batch());
        env.setActiveProfiles("amq-exclusive-reply-to");
        env.setProperty(REPLY, "node.1");
        var exclusive = new HttpAddresses(env).client("jira");
        assertNotEquals(replyTo(exclusive.single()), replyTo(exclusive.batch()));
        assertEquals("PRIVILEGED.QUEUE.ADAPTER.JIRA.REP.V1.BATCH.node.1", replyTo(exclusive.batch()));
        env.setProperty("chthonios.adapter.http.parallel.queue.suffix", ".ALL");
        assertTrue(new HttpAddresses(env).server("jira", null, null, null).batch().endsWith(".REQ.V1.ALL"));
    }

    @Test
    void rejectsAmbiguousOptionsAndNames() {
        for (String name : new String[]{"", "A", "1x", "x.y", "x_1", "a".repeat(64)}) {
            assertThrows(IllegalArgumentException.class, () -> new HttpAddresses(env).client(name));
        }
        for (String uri : new String[]{"direct:foo", "jms:queue:Q?replyTo=R",
                "jms:queue:Q?replyTo=R&replyTo=S", "jms:queue:Q?replyToType=Temporary&replyTo=R"}) {
            env.setProperty(CLIENT + "sdk-uri", uri);
            assertThrows(IllegalArgumentException.class, this::client);
        }
        env.setProperty(CLIENT + "sdk-uri", "jms:queue:Q?replyToType=Exclusive&replyTo=R");
        env.setProperty(CLIENT + "batch-sdk-uri", "jms:queue:B?replyToType=Exclusive&replyTo=R");
        assertThrows(IllegalArgumentException.class, this::client);
        env.setProperty(CLIENT + "batch-sdk-uri", "jms:queue:B?replyToType=Exclusive&replyTo=S");
        assertEquals("S", replyTo(client().batch()));
    }

    @Test
    void rejectsRepliesThatAreRequestQueues() {
        env.setProperty(CLIENT + "sdk-uri", "jms:queue:Q?replyToType=Exclusive&replyTo=B");
        env.setProperty(CLIENT + "batch-sdk-uri", "jms:queue:B?replyToType=Exclusive&replyTo=S");
        assertThrows(IllegalArgumentException.class, () -> new HttpAddresses(env));
    }

    @Test
    void rejectsConsumerReplyMatchingItsOwnRequest() {
        var addresses = new HttpAddresses(env);
        assertThrows(IllegalArgumentException.class, () -> addresses.server("one", null,
                "jms:queue:A?replyTo=A", "jms:queue:B?replyTo=C"));
    }

    @Test
    void rejectsExclusiveRepliesSharedAcrossConfiguredClients() {
        env.setActiveProfiles("amq-exclusive-reply-to");
        env.setProperty(REPLY, "node");
        env.setProperty(CLIENT + "sdk-uri", "jms:queue:Q?replyTo=R");
        env.setProperty(CLIENT + "batch-sdk-uri", "jms:queue:B?replyTo=S");
        env.setProperty("chthonios.adapter.http.clients.jira.sdk-uri", "jms:queue:J?replyTo=S");
        env.setProperty("chthonios.adapter.http.clients.jira.batch-sdk-uri", "jms:queue:K?replyTo=T");
        assertThrows(IllegalArgumentException.class, () -> new HttpAddresses(env));
    }

    @Test
    void rejectsOtherClientsRequestsAsReplies() {
        env.setProperty(CLIENT + "sdk-uri", "jms:queue:Q?replyToType=Exclusive&replyTo=J.BATCH");
        env.setProperty(CLIENT + "batch-sdk-uri", "jms:queue:B?replyToType=Exclusive&replyTo=S");
        env.setProperty("chthonios.adapter.http.clients.jira.sdk-uri", "jms:queue:J?requestTimeout=2000");
        assertThrows(IllegalArgumentException.class, () -> new HttpAddresses(env));
    }

    @Test
    void conventionChecksKnownQueuesWithoutRegisteringNames() {
        env.setActiveProfiles("amq-exclusive-reply-to");
        env.setProperty(REPLY, "node");
        env.setProperty(CLIENT + "sdk-uri", "jms:queue:PRIVILEGED.QUEUE.ADAPTER.JIRA.REP.V1.node"
                + "?replyTo=PRIVILEGED.QUEUE.ADAPTER.SLACK.REP.V1.BATCH.node");
        env.setProperty(CLIENT + "batch-sdk-uri", "jms:queue:B?replyTo=PRIVILEGED.QUEUE.ADAPTER.SNOW.REQ.V1");
        var addresses = new HttpAddresses(env);
        assertAll(
                () -> assertThrows(IllegalArgumentException.class, () -> addresses.client("jira")),
                () -> assertThrows(IllegalArgumentException.class, () -> addresses.client("slack")),
                () -> assertThrows(IllegalArgumentException.class, () -> addresses.client("snow")));
        assertEquals("PRIVILEGED.QUEUE.ADAPTER.OTHER.REP.V1.node", replyTo(addresses.client("other").single()));
    }

    @Test
    void rejectsDisabledOrOverriddenJmsReplies() {
        var addresses = new HttpAddresses(env);
        for (String option : new String[]{"disableReplyTo=true", "replyToOverride=R", "exchangePattern=InOnly",
                "disable-reply-to=true", "configuration.replyToOverride=R", "reply-to=R", "configuration.replyToType=Shared"}) {
            String unsafe = "jms:queue:Q?" + option;
            for (String property : new String[]{"sdk-uri", "batch-sdk-uri"}) {
                var client = new MockEnvironment().withProperty(CLIENT + property, unsafe);
                assertThrows(IllegalArgumentException.class, () -> new HttpAddresses(client), property + " " + option);
            }
            assertThrows(IllegalArgumentException.class, () -> addresses.server("gitlab", null, unsafe, null));
            assertThrows(IllegalArgumentException.class, () -> addresses.server("gitlab", null, null, unsafe));
        }
        env.setProperty(CLIENT + "sdk-uri", "jms:queue:Q?disableReplyTo=false&exchangePattern=InOut");
        assertEquals("jms:queue:Q.BATCH?disableReplyTo=false&exchangePattern=InOut", client().batch());
    }

    @Test
    void managedResolverUsesDeploymentSuffix() {
        env.setActiveProfiles("amq-exclusive-reply-to");
        env.setProperty("location", "#{'syd'.toUpperCase()}");
        env.setProperty(REPLY, "ALL.${location}.#{'local-0'.substring(6)}");
        try (var context = new AnnotationConfigApplicationContext()) {
            context.setEnvironment(env);
            context.register(HttpAddresses.class);
            context.refresh();
            assertEquals("PRIVILEGED.QUEUE.ADAPTER.GITLAB.REP.V1.ALL.SYD.0",
                    replyTo(context.getBean(HttpAddresses.class).client("gitlab").single()));
        }
    }

    @Test
    void rejectsConflictingClusterOptions() {
        env.setActiveProfiles("http");
        env.setProperty(CLIENT + "sdk-uri", "https://peer.test/foo?httpMethod=GET");
        assertThrows(IllegalArgumentException.class, this::client);
        env.setProperty(CLIENT + "sdk-uri", "https://peer.test/foo?bridgeEndpoint=false");
        assertThrows(IllegalArgumentException.class, this::client);
    }

    @Test
    void requiresSafeInstanceSuffix() {
        env.setActiveProfiles("amq-exclusive-reply-to");
        assertThrows(IllegalArgumentException.class, this::client);
        for (String suffix : new String[]{"", " ", "a&replyTo=R", "a?b", "a#b"}) {
            env.setProperty(REPLY, suffix);
            assertThrows(IllegalArgumentException.class, this::client);
        }
    }

    private HttpAddresses.Endpoints client() {
        return new HttpAddresses(env).client("gitlab");
    }

    private static String replyTo(String uri) {
        return uri.split("replyTo=")[1].split("&")[0];
    }
}
