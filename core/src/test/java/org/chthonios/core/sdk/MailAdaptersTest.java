package org.chthonios.core.sdk;

import com.sun.net.httpserver.HttpServer;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.impl.DefaultCamelContext;
import org.chthonios.core.model.mail.MailRequest;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import static org.chthonios.core.bus.Headers.*;
import static org.junit.jupiter.api.Assertions.*;

class MailAdaptersTest {
    private static final String CLIENT = "chthonios.adapter.mail.clients.corporate.";
    private static final String HTTP = "chthonios.adapter.http.clients.corporate.";
    private static final String QUEUE = "PRIVILEGED.QUEUE.ADAPTER.MAIL.CORPORATE.REQ.V1";
    private final MockEnvironment env = new MockEnvironment();

    @Test
    void exposesOnlyNamedMailOperations() throws Exception {
        var api = Arrays.stream(MailAdapters.class.getMethods())
                .filter(method -> method.getDeclaringClass() != Object.class)
                .collect(Collectors.toSet());
        assertEquals(Set.of(MailAdapters.class.getMethod("get", String.class),
                MailAdapters.class.getMethod("send", String.class, String.class, Map.class),
                MailAdapters.class.getMethod("send", String.class, MailRequest.class, Map.class)), api);
    }

    @Test
    void defaultPortAliasesCollideWithoutExtendingCredentialTrust() {
        env.setActiveProfiles("http");
        for (String scheme : List.of("http", "https")) {
            String host = scheme + "://peer.test";
            String implicit = host + "/mail/exchange/mail";
            String explicit = host + (scheme.equals("http") ? ":80" : ":443") + "/mail/exchange/mail";
            for (String mail : List.of(implicit, explicit)) {
                String alias = mail.equals(implicit) ? explicit : implicit;
                env.setProperty(CLIENT + "sdk-uri", mail);
                env.setProperty(HTTP + "sdk-uri", host + ":8443/mail/exchange/mail");
                var keys = new ClusterPassphrases(env);
                assertTrue(keys.outboundEndpoint(mail).contains("httpClientConfigurer="));
                assertEquals(alias, keys.outboundEndpoint(alias));
                env.setProperty(HTTP + "sdk-uri", alias);
                assertThrows(IllegalArgumentException.class, () -> new MailAddresses(env), mail);
            }
        }
    }

    @Test
    void peerComparisonIgnoresHexEscapeCaseButPreservesPathCase() {
        env.setActiveProfiles("http");
        env.setProperty(CLIENT + "sdk-uri", "https://peer.test/a%7Eb/mail/exchange/mail");
        env.setProperty(HTTP + "sdk-uri", "https://peer.test:443/A%7eb/mail/exchange/mail");
        assertDoesNotThrow(() -> new MailAddresses(env));
        for (String host : List.of("https://peer.test", "https://peer.test:443")) {
            env.setProperty(HTTP + "sdk-uri", host + "/a%7eb/mail/exchange/mail");
            assertThrows(IllegalArgumentException.class, () -> new MailAddresses(env), host);
        }
    }

    @Test
    void remoteNameAndIsolation() {
        var http = new HttpAddresses(env).client("corporate");
        var mail = new MailAddresses(env).resolve("corporate");
        assertNotEquals(http.single(), mail.uri());
        assertTrue(mail.uri().contains("MAIL.CORPORATE"));
        assertTrue(mail.uri().startsWith("jms:queue:" + QUEUE + "?requestTimeout="));
        assertFalse(mail.uri().contains("replyTo"));
        env.setActiveProfiles("amq-exclusive-reply-to");
        env.setProperty("chthonios.service.replyto.suffix", "node.1");
        String exclusive = new MailAddresses(env).resolve("corporate").uri();
        assertTrue(exclusive.contains("replyToType=Exclusive"));
        assertTrue(exclusive.contains("replyTo=PRIVILEGED.QUEUE.ADAPTER.MAIL.CORPORATE.REP.V1.node.1"));
        env.setActiveProfiles("standalone");
        assertEquals("direct:" + QUEUE, new MailAddresses(env).resolve("corporate").uri());
        env.setActiveProfiles("http");
        env.setProperty("chthonios.service.http.url", "https://peer.test/");
        var peer = new MailAddresses(env).resolve("corporate");
        assertTrue(peer.uri().startsWith("https://peer.test/mail/exchange/mail?httpMethod=POST&"));
        assertTrue(peer.uri().contains("responseTimeout="));
    }

    @Test
    void unboundServerPortCannotBecomeAMailTarget() {
        env.setActiveProfiles("http");
        env.setProperty("server.port", "0");
        env.setProperty("chthonios.service.http.url", "http://localhost:${local.server.port:0}");
        String zero = "http://localhost:0/mail/exchange/mail";
        var mail = new MailAddresses(env);
        assertTrue(mail.clusterTargets().isEmpty());
        assertEquals(zero, new ClusterPassphrases(env).outboundEndpoint(zero));
        assertThrows(IllegalArgumentException.class, () -> mail.resolve("corporate"));
        env.setProperty(CLIENT + "sdk-uri", zero);
        assertThrows(IllegalArgumentException.class, () -> new MailAddresses(env));
        env.setProperty(CLIENT + "sdk-uri", "https://peer.test/mail/exchange/mail");
        var configured = new MailAddresses(env);
        assertTrue(configured.resolve("corporate").uri().startsWith("https://peer.test/mail/exchange/mail?"));
        assertThrows(IllegalArgumentException.class, () -> configured.resolve("other"));
        env.setProperty("local.server.port", "8271");
        assertTrue(new MailAddresses(env).resolve("other").uri().startsWith("http://localhost:8271/mail/exchange/mail?"));
    }

    @Test
    void onlyExactMailTargetsReceiveClusterAuthentication() {
        env.setActiveProfiles("http");
        env.setProperty(CLIENT + "sdk-uri", "https://other.test/mail/exchange/mail");
        var keys = new ClusterPassphrases(env);
        for (String base : List.of("http://localhost:8080", "https://other.test")) {
            String target = base + "/mail/exchange/mail";
            assertTrue(keys.outboundEndpoint(target).contains("httpClientConfigurer=#bean:clusterPassphrases"));
            assertEquals(target + "/other", keys.outboundEndpoint(target + "/other"));
        }
        env.setProperty(HTTP + "sdk-uri", "https://other.test/mail/exchange/mail");
        assertThrows(IllegalArgumentException.class, () -> new MailAddresses(env));
    }

    @Test
    void oneMailRelayCanServeManyNames() {
        env.setActiveProfiles("http");
        env.setProperty(CLIENT + "service-name", "custom");
        env.setProperty("chthonios.adapter.mail.clients.other.service-name", "second");
        var addresses = new MailAddresses(env);
        assertEquals(addresses.resolve("corporate").uri(), addresses.resolve("other").uri());
        assertEquals(addresses.resolve("corporate").uri(), addresses.resolve("third").uri());
    }

    @Test
    void clusterPostAuthenticatesOnceEvenOnRetryableHttpError() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var calls = new AtomicInteger();
        var credential = new AtomicReference<String>();
        server.createContext("/mail/exchange/mail", exchange -> {
            try (exchange) {
                calls.incrementAndGet();
                credential.set(exchange.getRequestHeaders().getFirst(CLUSTER_PASSPHRASE));
                exchange.sendResponseHeaders(503, -1);
            }
        });
        server.start();
        try (var camel = new DefaultCamelContext()) {
            env.setActiveProfiles("http");
            env.setProperty("chthonios.service.http.url", "http://127.0.0.1:" + server.getAddress().getPort());
            env.setProperty("chthonios.cluster.passphrase", "active,old");
            var keys = new ClusterPassphrases(env);
            camel.getRegistry().bind("mailClusterPassphrases", keys.mailClusterPassphrases());
            camel.start();
            var sdk = new MailAdapters(new MailAddresses(env), camel.createProducerTemplate(),
                    JsonMapper.builder().build(), keys);
            assertThrows(IOException.class, () -> sdk.send("corporate", "body", Map.of(CLUSTER_PASSPHRASE, "fake")));
            assertEquals(1, calls.get());
            assertEquals("active", credential.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void rejectsInvalidNamesIncompatibleTransportsAndUnboundedWaits() {
        var mail = new MailAddresses(env);
        for (String name : List.of("Bad", "", "direct:Q", "x".repeat(64))) {
            assertThrows(IllegalArgumentException.class, () -> mail.resolve(name));
        }
        for (String uri : List.of("direct:other", "jms:queue:Q?requestTimeout=0",
                "jms:queue:Q?replyTo=Q", "jms:queue:Q?reply-to-override=R")) {
            env.setProperty(CLIENT + "sdk-uri", uri);
            assertThrows(IllegalArgumentException.class, () -> new MailAddresses(env), uri);
        }
        env.setActiveProfiles("http");
        for (String uri : List.of("https://peer.test/http/exchange/http", "https://user@peer.test/mail/exchange/mail",
                "https://peer.test/mail/exchange/mail?responseTimeout=0")) {
            env.setProperty(CLIENT + "sdk-uri", uri);
            assertThrows(IllegalArgumentException.class, () -> new MailAddresses(env), uri);
        }
    }

    @Test
    void clientsCannotCrossRequestAndReplyDestinations() {
        env.setProperty(HTTP + "sdk-uri", "jms:queue:HTTP?replyTo=A");
        env.setProperty(HTTP + "batch-sdk-uri", "jms:queue:BATCH?replyTo=B");
        for (String uri : List.of("jms:queue:HTTP", "jms:queue:BATCH?requestTimeout=20000", "jms:queue:A",
                "jms:queue:Q?replyTo=HTTP", "jms:queue:Q?replyTo=B")) {
            env.setProperty(CLIENT + "sdk-uri", uri);
            assertThrows(IllegalArgumentException.class, () -> new MailAddresses(env), uri);
        }
    }

    @Test
    void lateLocalDeclarationsProtectConventionHandlesInBothDirections() {
        env.setActiveProfiles("standalone");
        var http = new HttpAddresses(env);
        var mail = new MailAddresses(env, http);
        var handle = new MailAdapters(mail, null, JsonMapper.builder().build(), new ClusterPassphrases(env)).get("corporate");
        var httpHandle = http.handle("other");
        http.validateLocalQueues(List.of(http.server("corporate", null, "direct:" + QUEUE, null)));
        assertThrows(IllegalArgumentException.class, () -> handle.send("secret", Map.of()));
        mail.validateLocalQueues(List.of(mail.server("custom", null, "direct:PRIVILEGED.QUEUE.ADAPTER.OTHER.REQ.V1")));
        assertThrows(IllegalArgumentException.class, httpHandle::get);
        assertThrows(IllegalArgumentException.class, () -> mail.resolve("corporate"));
    }

    @Test
    void rejectsUnsupportedMetadataAndEmptyCorrelationBeforeSending() {
        var sdk = new MailAdapters(new MailAddresses(env), null, JsonMapper.builder().build(), new ClusterPassphrases(env));
        for (var headers : List.of(Map.of("x-chth-message-mail-password", "secret"), Map.of(CORRELATION_ID, " "))) {
            assertThrows(IllegalArgumentException.class, () -> sdk.send("corporate", "text", headers));
        }
    }

    @Test
    void sendsCanonicalJsonAndOnlyPermittedHeaders() throws Exception {
        env.setActiveProfiles("standalone");
        var json = JsonMapper.builder().build();
        var bodies = new ArrayList<String>();
        var headers = new ArrayList<Map<String, Object>>();
        try (var camel = new DefaultCamelContext(); var context = new AnnotationConfigApplicationContext()) {
            camel.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:" + QUEUE).process(exchange -> {
                        var message = exchange.getMessage();
                        bodies.add(message.getBody(String.class));
                        headers.add(Map.copyOf(message.getHeaders()));
                        message.setHeader("x-chth-private", "private");
                        message.setHeader(MAIL_STATUS, bodies.size() == 3 ? "invalid" : 200);
                        message.setBody("{\"status\":\"accepted\"}");
                    });
                }
            });
            camel.start();
            context.setEnvironment(env);
            context.register(HttpAddresses.class, MailAddresses.class, ClusterPassphrases.class, MailAdapters.class);
            context.registerBean(JsonMapper.class, () -> json);
            context.registerBean(ProducerTemplate.class, () -> camel.createProducerTemplate());
            context.refresh();
            var sdk = context.getBean(MailAdapters.class);
            var reply = sdk.send("corporate", "{\"x\":1}", Map.of(
                    CORRELATION_ID, "trace", "x-chth-message-to", "ops@example.org",
                    "Authorization", "secret", MAIL_ADAPTER, "other", CLUSTER_PASSPHRASE, "wrong"));
            assertEquals("accepted", reply.getBody().status());
            assertEquals(Map.of(CORRELATION_ID, "trace", MAIL_STATUS, "200"), reply.getHeaders());
            assertEquals(Map.of(CORRELATION_ID, "trace", "x-chth-message-to", "ops@example.org",
                    MAIL_ADAPTER, "corporate"), headers.getFirst());
            assertEquals("\"{\\\"x\\\":1}\"", bodies.getFirst());
            var request = new MailRequest(List.of("to@example.org"), null, null, null, null, "Title", "body", false, null);
            var named = sdk.get("corporate");
            named.send(request, Map.of());
            assertEquals("body", json.readTree(bodies.get(1)).get("content").asString());
            assertNotNull(headers.get(1).get(CORRELATION_ID));
            assertThrows(IllegalStateException.class, () -> sdk.send("corporate", request, Map.of()));
            assertThrows(IllegalArgumentException.class, () -> named.send("body", Map.of(CORRELATION_ID, "x\ry")));
            assertEquals(3, bodies.size());
        }
    }
}
