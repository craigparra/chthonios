package org.chthonios.core.sdk;

import com.sun.net.httpserver.HttpServer;
import org.apache.camel.Processor;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.impl.DefaultCamelContext;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.model.user.ChannelChoice;
import org.chthonios.core.model.user.DirectoryFacets;
import org.chthonios.core.model.user.DirectoryPage;
import org.chthonios.core.model.user.LinkView;
import org.chthonios.core.model.user.OrgNode;
import org.chthonios.core.model.user.Addresses;
import org.chthonios.core.model.user.GroupSelector;
import org.chthonios.core.model.user.Recipient;
import org.chthonios.core.model.user.ResolveReply;
import org.chthonios.core.model.user.ResolveRequest;
import org.chthonios.core.model.user.SectionResult;
import org.chthonios.core.model.user.TypePreference;
import org.chthonios.core.model.user.UserCard;
import org.chthonios.core.model.user.UserPreferences;
import org.chthonios.core.model.user.UserProfile;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.io.support.ResourcePropertySource;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.chthonios.core.bus.Headers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class UsersTest {
    private static final String DIRECT = "direct:PRIVILEGED.QUEUE.SERVICE.USER.REQ.V1";
    private static final Instant AT = Instant.parse("2026-12-18T01:02:03Z");
    private static final UserCard ALICE = new UserCard("alice", "Alice", "alice@example.org", null, "Research",
            null, null, null, null, null, "bob");
    private static final LinkView GITLAB = new LinkView("gitlab", "admin", "verified", AT, null);
    private static final UserPreferences PREFERENCES = new UserPreferences(
            Map.of("inbox/message", new TypePreference(List.of(new ChannelChoice("mail", null)), false)), 3);
    private final JsonMapper json = JsonMapper.shared();
    private final MockEnvironment env = new MockEnvironment();

    /** Answers each operation with its model. A numeric correlation is the status to refuse with. */
    private Object reply(String operation) {
        return switch (operation) {
            case "search" -> new DirectoryPage(List.of(ALICE), 1, AT, false);
            case "facets" -> new DirectoryFacets(List.of("Research"), List.of(), List.of(), List.of(), AT, true);
            case "tree" -> new OrgNode(ALICE, List.of());
            case "card" -> ALICE;
            case "links" -> new LinkView[]{GITLAB};
            case "assertLink", "suspendLink", "revokeLink", "assertGroupLink", "removeGroupLink" -> GITLAB;
            case "preferences", "savePreferences", "resetPreferences" -> PREFERENCES;
            case "resolve" -> new ResolveReply(List.of(new Recipient("alice", "user",
                    new Addresses(List.of("alice@example.org"), null, null, List.of("user:alice")), null, true)), null, null,
                    AT, false);
            default -> new UserProfile("alice", "person", ALICE, List.of("staff"),
                    List.of(new SectionResult("directory", "ok", null)), List.of(), List.of(), null, AT, false);
        };
    }

    @Test void sdkAcrossProfiles() throws Exception {
        // Direct exchange: one JSON command per call and only protocol headers.
        var bodies = new ArrayList<String>();
        var headers = new ArrayList<Map<String, Object>>();
        env.setActiveProfiles("standalone");
        try (var camel = new DefaultCamelContext()) {
            camel.addRoutes(new RouteBuilder() {
                @Override public void configure() {
                    from(DIRECT).process(exchange -> {
                        var message = exchange.getMessage();
                        headers.add(Map.copyOf(message.getHeaders()));
                        bodies.add(message.getBody(String.class));
                        String correlation = message.getHeader(CORRELATION_ID, String.class);
                        if (correlation.matches("[0-9]{3}")) {
                            message.setHeader(USER_STATUS, correlation);
                            message.setBody("{\"error\":\"private\"}");
                        } else {
                            message.setHeader(USER_STATUS, "200");
                            message.setBody(json.writeValueAsString(reply(message.getHeader(USER_OPERATION,
                                    String.class))));
                        }
                    });
                }
            });
            camel.start();
            var sdk = new Users("", new HttpAddresses(env), env, camel.createProducerTemplate());
            var caller = Map.of("Authorization", "Bearer synthetic", CORRELATION_ID, "trace",
                    IAM_AUTH_SUBJECT, "forged", CLUSTER_PASSPHRASE, "fake", "CamelHttpUri", "elsewhere");

            var page = sdk.search("al", Map.of("department", "Research"), 2, 10, caller);
            assertEquals(reply("search"), page.getBody());
            assertEquals(Map.of(USER_STATUS, "200", CORRELATION_ID, "trace"), page.getHeaders());
            assertEquals(Map.of(USER_OPERATION, "search", IAM_TOKEN, "synthetic", CORRELATION_ID, "trace"),
                    headers.getFirst());
            assertEquals(json.readTree("{\"q\":\"al\",\"facets\":{\"department\":\"Research\"},\"page\":2,\"size\":10}"),
                    json.readTree(bodies.getFirst()));
            sdk.search(null, null, null, null, caller);
            assertEquals(json.readTree("{}"), json.readTree(bodies.getLast()));

            var raw = Map.of(IAM_TOKEN, "raw");
            assertEquals(reply("facets"), sdk.facets(raw).getBody());
            assertEquals(json.readTree("{}"), json.readTree(bodies.getLast()));
            assertEquals(reply("tree"), sdk.tree("alice", raw).getBody());
            assertEquals(json.readTree("{\"root\":\"alice\"}"), json.readTree(bodies.getLast()));
            assertEquals(reply("tree"), sdk.tree(null, raw).getBody());
            assertEquals(json.readTree("{}"), json.readTree(bodies.getLast()));
            assertEquals(reply("card"), sdk.card("alice", raw).getBody());
            assertEquals(json.readTree("{\"subject\":\"alice\"}"), json.readTree(bodies.getLast()));
            assertEquals(reply("profile"), sdk.profile("alice", raw).getBody());
            assertEquals(json.readTree("{\"subject\":\"alice\"}"), json.readTree(bodies.getLast()));
            assertArrayEquals((Object[]) reply("links"), sdk.links(raw).getBody());
            assertEquals("links", headers.getLast().get(USER_OPERATION));
            assertEquals(json.readTree("{}"), json.readTree(bodies.getLast()));
            assertEquals(GITLAB, sdk.assertLink("alice", "gitlab", "101", raw).getBody());
            assertEquals("assertLink", headers.getLast().get(USER_OPERATION));
            assertEquals(json.readTree("{\"subject\":\"alice\",\"instance\":\"gitlab\",\"externalId\":\"101\"}"),
                    json.readTree(bodies.getLast()));
            assertEquals(GITLAB, sdk.assertGroupLink("all-staff", "gitlab", "#staff", raw).getBody());
            assertEquals("assertGroupLink", headers.getLast().get(USER_OPERATION));
            assertEquals(json.readTree("{\"group\":\"all-staff\",\"instance\":\"gitlab\",\"target\":\"#staff\"}"),
                    json.readTree(bodies.getLast()));
            assertEquals(GITLAB, sdk.removeGroupLink("all-staff", "gitlab", raw).getBody());
            assertEquals("removeGroupLink", headers.getLast().get(USER_OPERATION));
            assertEquals(json.readTree("{\"group\":\"all-staff\",\"instance\":\"gitlab\"}"),
                    json.readTree(bodies.getLast()));
            assertEquals(GITLAB, sdk.suspendLink("alice", "gitlab", raw).getBody());
            assertEquals("suspendLink", headers.getLast().get(USER_OPERATION));
            assertEquals(json.readTree("{\"subject\":\"alice\",\"instance\":\"gitlab\"}"),
                    json.readTree(bodies.getLast()));
            assertEquals(GITLAB, sdk.revokeLink("alice", "gitlab", raw).getBody());
            assertEquals("revokeLink", headers.getLast().get(USER_OPERATION));
            assertEquals(json.readTree("{\"subject\":\"alice\",\"instance\":\"gitlab\"}"),
                    json.readTree(bodies.getLast()));
            assertEquals(PREFERENCES, sdk.preferences(raw).getBody());
            assertEquals("preferences", headers.getLast().get(USER_OPERATION));
            assertFalse(headers.getLast().containsKey(USER_VERSION));
            assertEquals(json.readTree("{}"), json.readTree(bodies.getLast()));
            var saved = sdk.savePreferences(2, PREFERENCES, raw);
            assertEquals(PREFERENCES, saved.getBody());
            assertEquals("savePreferences", headers.getLast().get(USER_OPERATION));
            assertEquals("2", headers.getLast().get(USER_VERSION));
            assertEquals(json.readTree("{\"types\":{\"inbox/message\":{\"channels\":[{\"transport\":\"mail\"}],"
                    + "\"optOut\":false}}}"), json.readTree(bodies.getLast()));
            assertEquals(PREFERENCES, sdk.resetPreferences(raw).getBody());
            assertEquals("resetPreferences", headers.getLast().get(USER_OPERATION));
            assertThrows(IllegalArgumentException.class, () -> sdk.savePreferences(-1, PREFERENCES, raw));
            assertThrows(IllegalArgumentException.class, () -> sdk.savePreferences(0, null, raw));
            var request = new ResolveRequest(List.of("alice"), List.of(new GroupSelector("all-staff", true)), "inbox/message");
            var resolved = sdk.resolve(request, raw);
            assertEquals(reply("resolve"), resolved.getBody());
            assertEquals("resolve", headers.getLast().get(USER_OPERATION));
            assertEquals(json.readTree("{\"users\":[\"alice\"],\"groups\":[{\"name\":\"all-staff\","
                    + "\"expand\":true}],\"type\":\"inbox/message\"}"), json.readTree(bodies.getLast()));
            assertThrows(IllegalArgumentException.class, () -> sdk.resolve(null, raw));
            var me = sdk.me(null);
            assertEquals(reply("me"), me.getBody());
            assertEquals("me", headers.getLast().get(USER_OPERATION));
            assertFalse(headers.getLast().containsKey(IAM_TOKEN));
            assertNotNull(me.getHeader(CORRELATION_ID));
            assertEquals(me.getHeader(CORRELATION_ID), headers.getLast().get(CORRELATION_ID));

            // Correlation comes from the thread when the caller sends none.
            var previous = ThreadLocalState.headers.get();
            ThreadLocalState.headers.remove();
            try {
                ThreadLocalState.putCorrelationId("thread-trace");
                assertEquals("thread-trace", sdk.facets(raw).getHeader(CORRELATION_ID));
                ThreadLocalState.putCorrelationId("trace\r\n");
                int sent = bodies.size();
                assertThrows(IllegalArgumentException.class, () -> sdk.facets(raw));
                assertEquals(sent, bodies.size());
            } finally {
                ThreadLocalState.headers.set(previous);
            }

            // Refusals carry only the status, never the reply body.
            for (String status : List.of("403", "404", "503")) {
                var refused = sdk.profile("alice", Map.of(IAM_TOKEN, "raw", CORRELATION_ID, status));
                assertEquals(Map.of(USER_STATUS, status, CORRELATION_ID, status), refused.getHeaders());
                assertNull(refused.getBody());
            }
            int sent = bodies.size();
            for (var invalid : List.<Map<String, String>>of(Map.of("Authorization", "Bearer one", IAM_TOKEN, "two"),
                    Map.of("Authorization", "Basic one"), Map.of(IAM_TOKEN, "bad\r\n"))) {
                assertThrows(IllegalArgumentException.class, () -> sdk.me(invalid));
            }
            assertThrows(IllegalArgumentException.class, () -> sdk.card(" ", raw));
            assertThrows(IllegalArgumentException.class, () -> sdk.profile(null, raw));
            assertThrows(IllegalArgumentException.class, () -> sdk.assertLink("alice", "gitlab", " ", raw));
            assertThrows(IllegalArgumentException.class, () -> sdk.assertLink("alice", null, "101", raw));
            assertThrows(IllegalArgumentException.class, () -> sdk.assertGroupLink("all-staff", "gitlab", " ", raw));
            assertThrows(IllegalArgumentException.class, () -> sdk.assertGroupLink(null, "gitlab", "#x", raw));
            assertThrows(IllegalArgumentException.class, () -> sdk.removeGroupLink("all-staff", "", raw));
            assertThrows(IllegalArgumentException.class, () -> sdk.suspendLink(" ", "gitlab", raw));
            assertThrows(IllegalArgumentException.class, () -> sdk.revokeLink("alice", "", raw));
            assertEquals(sent, bodies.size());
        }

        // A reply for another correlation, or with no valid status, is not accepted.
        try (var camel = new DefaultCamelContext()) {
            camel.addRoutes(new RouteBuilder() {
                @Override public void configure() {
                    from(DIRECT).process(exchange -> {
                        var message = exchange.getMessage();
                        String correlation = message.getHeader(CORRELATION_ID, String.class);
                        message.setHeader(CORRELATION_ID, "other".equals(correlation) ? "elsewhere" : correlation);
                        message.setHeader(USER_STATUS, "bad".equals(correlation) ? "302" : "200");
                        // A newer service may add fields; an older SDK reads the ones it knows.
                        message.setBody("array".equals(correlation) ? "[]"
                                : "{\"cards\":[],\"total\":0,\"stale\":false,\"links\":{\"next\":2}}");
                    });
                }
            });
            camel.start();
            var sdk = new Users(DIRECT, new HttpAddresses(env), env, camel.createProducerTemplate());
            assertEquals(0, sdk.search(null, null, null, null, Map.of(CORRELATION_ID, "ok")).getBody().total());
            for (String invalid : List.of("other", "bad")) {
                assertThrows(IllegalStateException.class,
                        () -> sdk.search(null, null, null, null, Map.of(CORRELATION_ID, invalid)));
            }
            assertFalse(sdk.search(null, null, null, null, Map.of(CORRELATION_ID, "ok")).getBody().stale());
            assertThrows(IllegalStateException.class, () -> sdk.card("alice", Map.of(CORRELATION_ID, "array")));
        }

        // JMS: the request queue with a bounded wait, and an exclusive reply queue when configured.
        for (String profile : List.of("amq", "amq-exclusive-reply-to")) {
            var jms = new MockEnvironment();
            jms.setActiveProfiles(profile);
            jms.setProperty("chthonios.service.replyto.suffix", "test");
            jms.getPropertySources().addLast(new ResourcePropertySource("classpath:application-" + profile + ".properties"));
            var options = endpoint(jms);
            assertTrue(options.getKey().startsWith("jms:queue:PRIVILEGED.QUEUE.SERVICE.USER.REQ.V1?"), profile);
            assertEquals("30000", options.getValue().get("requestTimeout"), profile);
            if (profile.equals("amq-exclusive-reply-to")) {
                assertEquals("PRIVILEGED.QUEUE.SERVICE.USER.REP.V1.test", options.getValue().get("replyTo"));
            }
            jms.setProperty("chthonios.service.user.reply-timeout-ms", "5000");
            assertEquals("5000", endpoint(jms).getValue().get("requestTimeout"), profile);
        }

        // HTTP: only the configured peer receives the cluster key and the caller's token, in one attempt.
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var calls = new AtomicInteger();
        var received = new AtomicReference<com.sun.net.httpserver.Headers>();
        var request = new AtomicReference<String>();
        server.createContext("/user/exchange/user", exchange -> {
            try (exchange) {
                calls.incrementAndGet();
                received.set(exchange.getRequestHeaders());
                request.set(new String(exchange.getRequestBody().readAllBytes(), UTF_8));
                exchange.getResponseHeaders().set(CORRELATION_ID, exchange.getRequestHeaders().getFirst(CORRELATION_ID));
                exchange.getResponseHeaders().set(USER_STATUS, "404");
                byte[] body = "{}".getBytes(UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        try (var camel = new DefaultCamelContext(); var context = new AnnotationConfigApplicationContext()) {
            var http = new MockEnvironment();
            http.setActiveProfiles("http");
            http.getPropertySources().addLast(new ResourcePropertySource("classpath:application-http.properties"));
            http.setProperty("server.port", "0");
            http.setProperty("chthonios.service.http.url", "http://127.0.0.1:${local.server.port:0}");
            http.setProperty("chthonios.cluster.passphrase", "active,old");
            camel.start();
            context.setEnvironment(http);
            context.register(HttpAddresses.class, MailAddresses.class, ClusterPassphrases.class, Users.class);
            context.registerBean(ProducerTemplate.class, () -> camel.createProducerTemplate());
            context.refresh();
            var sdk = context.getBean(Users.class);
            http.setProperty("local.server.port", Integer.toString(server.getAddress().getPort()));
            camel.getRegistry().bind("userClusterPassphrases", context.getBean("userClusterPassphrases"));
            var missing = sdk.profile("alice", Map.of(IAM_TOKEN, "synthetic", CORRELATION_ID, "trace",
                    CLUSTER_PASSPHRASE, "fake", "CamelHttpPath", "/other"));
            assertEquals(Map.of(USER_STATUS, "404", CORRELATION_ID, "trace"), missing.getHeaders());
            assertNull(missing.getBody());
            assertEquals(1, calls.get());
            assertEquals("active", received.get().getFirst(CLUSTER_PASSPHRASE));
            assertEquals("synthetic", received.get().getFirst(IAM_TOKEN));
            assertEquals("profile", received.get().getFirst(USER_OPERATION));
            assertEquals(json.readTree("{\"subject\":\"alice\"}"), json.readTree(request.get()));
        } finally {
            server.stop(0);
        }
    }

    private Map.Entry<String, Map<String, String>> endpoint(MockEnvironment profile) throws Exception {
        var producer = mock(ProducerTemplate.class);
        var endpoint = new AtomicReference<String>();
        when(producer.request(anyString(), any(Processor.class))).thenAnswer(call -> {
            endpoint.set(call.getArgument(0));
            throw new IllegalStateException("No network");
        });
        var sdk = new Users(profile.getRequiredProperty("chthonios.service.user.queue.uri.sdk"),
                new HttpAddresses(profile), profile, producer);
        assertThrows(IOException.class, () -> sdk.facets(Map.of()));
        return Map.entry(endpoint.get(), HttpAddresses.options(endpoint.get()));
    }
}
