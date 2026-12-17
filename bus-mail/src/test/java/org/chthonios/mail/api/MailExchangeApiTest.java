package org.chthonios.mail.api;

import org.apache.activemq.artemis.core.server.embedded.EmbeddedActiveMQ;
import org.apache.camel.CamelContext;
import org.apache.camel.ProducerTemplate;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.model.mail.MailRequest;
import org.chthonios.core.sdk.ClusterPassphrases;
import org.chthonios.core.sdk.MailAdapters;
import org.chthonios.core.sdk.MailAddresses;
import org.chthonios.mail.Application;
import org.chthonios.mail.bus.SmtpCapture;
import org.chthonios.mail.conf.MailCatalog;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.TestSocketUtils;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import tools.jackson.databind.ObjectMapper;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.mail.bus.SmtpCapture.Mode.ACCEPT;
import static org.junit.jupiter.api.Assertions.*;

@Isolated
class MailExchangeApiTest {
    private static final String PATH = "/mail/exchange/mail";
    private static final String PREFIX = "chthonios.adapter.mail.adapters.";
    private static final String KEY = "current-marker";
    private static final String TO = "x-chth-message-to";
    private static final String CORRELATION = "opaque-42";
    private static final AtomicInteger BROKER = new AtomicInteger(300);
    @TempDir Path home;

    @AfterEach void clear() { ThreadLocalState.clear(); }

    private ConfigurableApplicationContext start(String profile, SmtpCapture... captures) {
        return start(profile, false, captures);
    }

    private ConfigurableApplicationContext start(String profile, boolean tls, SmtpCapture... captures) {
        int port = TestSocketUtils.findAvailableTcpPort();
        // Omit process and JVM property sources. Only the selected core transport profile is loaded,
        // bypassing the deployment application.properties and its file:./secret.properties import.
        var environment = new MockEnvironment();
        for (int i = 0; i < captures.length; i++) {
            var prefix = PREFIX + List.of("one", "two").get(i) + ".";
            environment.setProperty(prefix + "host", "127.0.0.1");
            environment.setProperty(prefix + "port", Integer.toString(captures[i].port()));
            environment.setProperty(prefix + "from", "sender@example.org");
            environment.setProperty(prefix + "starttls", Boolean.toString(tls));
        }
        var server = new SpringApplicationBuilder(Application.class).environment(environment).run(
                "--spring.config.location=optional:classpath:/application-" + profile + ".properties",
                "--spring.profiles.active=" + profile, "--spring.main.banner-mode=off",
                "--chthonios.service.health.category=MAIL",
                "--chthonios.service.versions.audience=jms:queue:PRIVILEGED.QUEUE.ADAPTER.INBOUND.MAIL.REQ.V1",
                "--server.address=127.0.0.1", "--server.port=" + port,
                "--management.server.address=127.0.0.1", "--management.server.port=0",
                "--springdoc.api-docs.enabled=false", "--springdoc.swagger-ui.enabled=false",
                "--logging.level.org.apache.activemq.audit=WARN", "--camel.component.jms.receive-timeout=100",
                "--spring.artemis.mode=embedded", "--spring.artemis.embedded.persistent=false",
                "--spring.artemis.embedded.server-id=" + BROKER.incrementAndGet(),
                "--spring.artemis.embedded.data-directory=" + home,
                "--chthonios.cluster.passphrase=" + KEY + ",previous-marker",
                "--chthonios.service.replyto.suffix=node.1", "--chthonios.home=" + home,
                "--chthonios.service.http.url=http://127.0.0.1:" + port,
                "--chthonios.adapter.mail.clients.other.service-name=alternate");
        try {
            verifyFixture(server, profile, port, tls, captures);
            return server;
        } catch (RuntimeException | AssertionError unsafe) {
            server.close();
            throw unsafe;
        }
    }

    // Fail closed before any send, without printing unexpected addresses or credentials.
    private void verifyFixture(ConfigurableApplicationContext server, String profile, int port, boolean tls,
                               SmtpCapture[] captures) {
        var catalog = server.getBean(MailCatalog.class);
        var addresses = server.getBean(MailAddresses.class);
        String base = "http://127.0.0.1:" + port;
        assertTrue(base.equals(server.getEnvironment().getRequiredProperty("chthonios.service.http.url")));
        assertTrue((KEY + ",previous-marker").equals(server.getEnvironment().getProperty("chthonios.cluster.passphrase")));
        boolean http = profile.equals("http");
        assertTrue(addresses.clusterTargets().equals(http ? Set.of(URI.create(base + PATH)) : Set.of()));
        assertEquals(captures.length, catalog.ordered().size());
        for (int i = 0; i < captures.length; i++) {
            String name = List.of("one", "two").get(i);
            var smtp = catalog.require(name);
            assertTrue("127.0.0.1".equals(smtp.host()) && smtp.port() == captures[i].port());
            assertTrue(smtp.username() == null && smtp.password() == null);
            assertTrue("sender@example.org".equals(smtp.from()) && smtp.starttls() == tls);
            String consumer = (profile.startsWith("amq") ? "jms:queue:" : "direct:")
                    + "PRIVILEGED.QUEUE.ADAPTER.MAIL." + (i == 0 ? "ONE" : "TWO") + ".REQ.V1";
            assertTrue(consumer.equals(smtp.consumerUri()));
            assertTrue((http ? base + PATH : consumer).equals(addresses.resolve(name).uri().split("[?]", 2)[0]));
        }
    }

    @Test void deploymentOverridesCannotRedirectFixture() throws Exception {
        try (var one = new SmtpCapture(ACCEPT); var two = new SmtpCapture(ACCEPT);
             var unwanted = new SmtpCapture(ACCEPT)) {
            var overrides = Files.writeString(home.resolve("secret.properties"), """
                    chthonios.adapter.mail.adapters.two.username=synthetic-user
                    chthonios.adapter.mail.adapters.two.password=synthetic-password
                    chthonios.adapter.mail.clients.two.sdk-uri=http://127.0.0.1:1/mail/exchange/mail
                    """);
            TestPropertyValues.of("spring.config.additional-location=" + overrides.toUri(),
                    PREFIX + "one.port=" + unwanted.port()).applyToSystemProperties(() -> {
                try (var server = start("http", one, two)) {
                    var sdk = server.getBean(MailAdapters.class);
                    for (String name : List.of("one", "two")) {
                        var reply = sdk.send(name, "isolated", Map.of(TO, "test@example.org"));
                        assertEquals("accepted", reply.getBody().status());
                    }
                    return null;
                }
            });
            assertEquals(1, one.dataCount());
            assertEquals(1, two.dataCount());
            assertEquals(0, unwanted.dataCount());
        }
    }

    private boolean mapped(ConfigurableApplicationContext context) {
        var mapping = context.getBean("requestMappingHandlerMapping", RequestMappingHandlerMapping.class);
        return mapping.getHandlerMethods().keySet().stream().anyMatch(info -> info.getPatternValues().contains(PATH));
    }

    @Test void clientAloneDoesNotRegisterRelayOrConsumer() {
        try (var server = start("http")) {
            assertFalse(mapped(server));
            assertNull(server.getBean(CamelContext.class).getRoute("other - Mail"));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"standalone", "amq", "amq-exclusive-reply-to", "http"})
    void namedDeliveryAcrossTransports(String profile) throws Exception {
        try (var one = new SmtpCapture(ACCEPT); var two = new SmtpCapture(ACCEPT);
             var server = start(profile, one, two)) {
            assertEquals("http".equals(profile), mapped(server));
            var sdk = server.getBean(MailAdapters.class);
            var headers = Map.of(TO, "first@example.org", CORRELATION_ID, CORRELATION);
            var first = sdk.get("one").send("{\"content\":\"literal\"}", headers);
            assertEquals("accepted", first.getBody().status());
            assertEquals(Map.of(MAIL_STATUS, "200", CORRELATION_ID, CORRELATION), first.getHeaders());
            assertEquals("{\"content\":\"literal\"}", one.message().getContent().toString().strip());
            assertEquals(0, two.dataCount());
            var mail = new MailRequest(List.of("next@example.org"), null, null, null, null,
                    "second", "content", true, null);
            var second = sdk.send("two", mail, Map.of(CORRELATION_ID, "other-id"));
            assertEquals("accepted", second.getBody().status());
            assertEquals("other-id", second.getHeader(CORRELATION_ID));
            assertEquals("second", two.message().getSubject());
            assertEquals(1, one.dataCount());
            assertEquals(1, two.dataCount());
            var rejected = sdk.send("one", "no recipient", Map.of(CORRELATION_ID, "invalid"));
            assertEquals("failed", rejected.getBody().status());
            assertEquals(Map.of(MAIL_STATUS, "400", CORRELATION_ID, "invalid"), rejected.getHeaders());
            assertEquals(1, one.dataCount());

            if (profile.startsWith("amq")) {
                var broker = server.getBean(EmbeddedActiveMQ.class).getActiveMQServer();
                if (profile.equals("amq")) {
                    assertTrue(Arrays.stream(broker.getActiveMQServerControl().getQueueNames())
                            .map(broker::locateQueue).anyMatch(queue -> queue.isTemporary() && queue.getConsumerCount() > 0));
                } else {
                    var env = new MockEnvironment().withProperty("chthonios.service.replyto.suffix", "node.2");
                    env.setActiveProfiles(profile);
                    var other = new MailAdapters(new MailAddresses(env), server.getBean(ProducerTemplate.class),
                            server.getBean(ObjectMapper.class), new ClusterPassphrases(env));
                    var reply = other.send("one", "node two", Map.of(TO, "next@example.org", CORRELATION_ID, "node-2"));
                    assertEquals("node-2", reply.getHeader(CORRELATION_ID));
                    assertEquals("accepted", reply.getBody().status());
                    for (String suffix : List.of("node.1", "node.2")) {
                        var queue = broker.locateQueue("PRIVILEGED.QUEUE.ADAPTER.MAIL.ONE.REP.V1." + suffix);
                        assertEquals(1, queue.getConsumerCount());
                    }
                }
            }
        }
    }

    @Test @ExtendWith(OutputCaptureExtension.class)
    void trustedMailRelay(CapturedOutput logs) throws Exception {
        try (var trusted = new SmtpCapture(ACCEPT); var other = new SmtpCapture(ACCEPT);
             var server = start("http", trusted, other); var peer = HttpClient.newHttpClient()) {
            var uri = URI.create(server.getEnvironment().getRequiredProperty("chthonios.service.http.url") + PATH);
            var request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json").header(CORRELATION_ID, CORRELATION)
                    .header(TO, "marker@example.org").POST(HttpRequest.BodyPublishers.ofString("\"payload-marker\""));
            var body = HttpResponse.BodyHandlers.ofString();
            assertEquals(401, peer.send(request.copy().header(MAIL_ADAPTER, "one").build(), body).statusCode());
            assertEquals(401, peer.send(request.copy().headers(CLUSTER_PASSPHRASE, "wrong", MAIL_ADAPTER, "one")
                    .build(), body).statusCode());
            request.header(CLUSTER_PASSPHRASE, "previous-marker");
            assertEquals(401, peer.send(request.copy().headers(CLUSTER_PASSPHRASE, KEY, MAIL_ADAPTER, "one")
                    .build(), body).statusCode());
            for (var invalid : List.of(request.copy(), request.copy().header(MAIL_ADAPTER, "other"),
                    request.copy().header(MAIL_ADAPTER, "direct:PRIVILEGED.QUEUE.ADAPTER.MAIL.TWO.REQ.V1"),
                    request.copy().header(MAIL_ADAPTER, uri.toString()),
                    request.copy().headers(MAIL_ADAPTER, "one", "X-Chth-Mail-Adapter", "two"),
                    request.copy().headers(MAIL_ADAPTER, "one", MAIL_ADAPTER, "one"),
                    request.copy().headers(MAIL_ADAPTER, "one", CORRELATION_ID, "duplicate"),
                    request.copy().headers(MAIL_ADAPTER, "one", TO, "second@example.org"))) {
                var response = peer.send(invalid.build(), body);
                assertEquals(400, response.statusCode());
                assertTrue(response.body().isEmpty());
            }
            var malformed = peer.send(request.copy().headers(MAIL_ADAPTER, "one", ATTACHMENTS_ID, "file-marker")
                    .POST(HttpRequest.BodyPublishers.ofString("{}")).build(), body);
            assertEquals(200, malformed.statusCode());
            assertEquals("400", malformed.headers().firstValue(MAIL_STATUS).orElseThrow());
            assertFalse(malformed.headers().map().containsKey(ATTACHMENTS_ID));
            assertFalse(malformed.body().contains("file-marker"));
            assertEquals(0, trusted.dataCount());
            assertEquals(0, other.dataCount());
            var response = peer.send(request.headers(MAIL_ADAPTER, "one", IAM_TOKEN, "caller-marker",
                    "CamelHttpUri", uri.toString(), "x-chth-message-mail-subject", "private-marker").build(), body);
            assertEquals(200, response.statusCode());
            assertEquals("accepted", server.getBean(ObjectMapper.class).readTree(response.body()).get("status").stringValue());
            assertEquals(CORRELATION, response.headers().firstValue(CORRELATION_ID).orElseThrow());
            assertEquals("200", response.headers().firstValue(MAIL_STATUS).orElseThrow());
            for (String key : List.of(CLUSTER_PASSPHRASE, IAM_TOKEN, ATTACHMENTS_ID, MAIL_ADAPTER, TO))
                assertFalse(response.headers().map().containsKey(key));
            assertEquals(1, trusted.dataCount());
            assertEquals("private-marker", trusted.message().getSubject());
            assertEquals(0, other.dataCount());
        }
        for (String secret : List.of(KEY, "previous-marker", "caller-marker", "private-marker",
                "marker@example.org", "payload-marker", "file-marker")) assertFalse(logs.getAll().contains(secret));
    }

    @Test void authenticatesAndSelectsBeforeReadingEvenChunkedBodies() throws Exception {
        try (var smtp = new SmtpCapture(ACCEPT); var server = start("http", smtp)) {
            var api = server.getBean(MailExchangeApi.class);
            var request = new MockHttpServletRequest() {
                @Override public jakarta.servlet.ServletInputStream getInputStream() {
                    throw new AssertionError("Premature body read");
                }
            };
            request.addHeader(CORRELATION_ID, CORRELATION);
            request.addHeader(MAIL_ADAPTER, "unknown");
            assertStatus(api, request, 401);
            request.addHeader(CLUSTER_PASSPHRASE, KEY);
            assertStatus(api, request, 400);
            request.removeHeader(MAIL_ADAPTER);
            request.addHeader(MAIL_ADAPTER, "one");
            byte[] tooLarge = new byte[8 * 1024 * 1024 + 1];
            request.setContent(tooLarge);
            assertStatus(api, request, 413);
            var chunked = new MockHttpServletRequest() {
                @Override public long getContentLengthLong() { return -1; }
            };
            chunked.addHeader(CLUSTER_PASSPHRASE, KEY);
            chunked.addHeader(MAIL_ADAPTER, "one");
            chunked.addHeader(CORRELATION_ID, CORRELATION);
            chunked.setContent(tooLarge);
            assertStatus(api, chunked, 413);
            chunked.setContent(new byte[]{'"', (byte) 0xff, '"'});
            assertStatus(api, chunked, 400);
            assertEquals(0, smtp.dataCount());
        }
    }

    private void assertStatus(MailExchangeApi api, MockHttpServletRequest request, int expected) throws Exception {
        ThreadLocalState.putCorrelationId("stale");
        var response = new MockHttpServletResponse();
        api.post(request, response);
        assertEquals(expected, response.getStatus());
        assertFalse(ThreadLocalState.hasCorrelationId());
        assertEquals(0, response.getContentAsByteArray().length);
    }

    @Test void formAndMultipartBodiesCannotBypassTheRelayLimit() throws Exception {
        try (var smtp = new SmtpCapture(ACCEPT); var server = start("http", smtp); var peer = HttpClient.newHttpClient()) {
            var uri = URI.create(server.getEnvironment().getRequiredProperty("chthonios.service.http.url") + PATH);
            for (String type : List.of("application/x-www-form-urlencoded", "multipart/form-data")) {
                var request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10))
                        .headers("Content-Type", type, CLUSTER_PASSPHRASE, KEY, MAIL_ADAPTER, "one",
                                TO, "a@example.org", CORRELATION_ID, CORRELATION)
                        .POST(HttpRequest.BodyPublishers.ofString("\"payload\"")).build();
                assertEquals(415, peer.send(request, HttpResponse.BodyHandlers.discarding()).statusCode());
            }
            assertEquals(0, smtp.dataCount());
        }
    }

    @Test void trustedStartTlsThroughClusterHttp() throws Exception {
        // Isolate the default context used by Angus. No change to the system trust store.
        SSLContext original = SSLContext.getDefault();
        try {
            SSLContext.setDefault(loopbackTls());
            try (var smtp = new SmtpCapture(SmtpCapture.Mode.REQUIRE_TLS);
                 var server = start("http", true, smtp)) {
                var reply = server.getBean(MailAdapters.class).send("one", "secure", Map.of(TO, "to@example.org"));
                assertEquals("accepted", reply.getBody().status());
                assertEquals("secure", smtp.message().getContent().toString().strip());
            }
        } finally {
            SSLContext.setDefault(original);
        }
    }

    private SSLContext loopbackTls() throws Exception {
        Path store = home.resolve("smtp.p12");
        String password = "fixture-pass";
        var keytool = Path.of(System.getProperty("java.home"), "bin", "keytool");
        var process = new ProcessBuilder(keytool.toString(), "-genkeypair", "-alias", "smtp", "-keyalg", "EC",
                "-dname", "CN=localhost", "-ext", "SAN=ip:127.0.0.1", "-validity", "1",
                "-storetype", "PKCS12", "-keystore", store.toString(), "-storepass", password).start();
        assertEquals(0, process.waitFor());
        var storeKeys = KeyStore.getInstance(store.toFile(), password.toCharArray());
        var keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(storeKeys, password.toCharArray());
        var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(storeKeys);
        var context = SSLContext.getInstance("TLS");
        context.init(keys.getKeyManagers(), trust.getTrustManagers(), null);
        return context;
    }
}
