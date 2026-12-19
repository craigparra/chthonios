package org.chthonios;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import org.chthonios.core.model.message.DeliveryResult;
import org.chthonios.core.model.message.MessageInput;
import org.chthonios.mail.bus.SmtpCapture;
import org.chthonios.message.conf.MessageCatalog;
import org.chthonios.message.resolve.MessageResolver;
import org.chthonios.message.service.DeliveryExecutor;
import org.chthonios.message.service.DeliveryPlanner;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

@Tag("system")
@Isolated("Uses a disposable JSSE trust store for the two real HTTP clients")
class TelstraDeliveryTest {
    private static final JsonMapper JSON = JsonMapper.shared();
    private static final String MIXED = """
            {"content":"Ready \\"now\\"\\n雪","transports":{
              "mail":{"to":["recipient@example.org"]},
              "im":{"to":["C01"]},
              "sms":{"to":["0491570006","+61491570007"],"tags":["release","test"]}
            }}
            """;
    private static final String GROUP = """
            {"status":"queued","to":["0491570006","+61491570007"],
             "messageId":["a4c56015-91ad-4903-83c9-862b1c191afa","b6c90ef8-b65e-4c97-aabb-4c7ec32492e7"]}
            """;
    private final AtomicInteger tokenPosts = new AtomicInteger();
    private final AtomicInteger messagePosts = new AtomicInteger();
    private final AtomicInteger slackPosts = new AtomicInteger();
    private final List<JsonNode> bodies = new CopyOnWriteArrayList<>();
    private final List<Headers> headers = new CopyOnWriteArrayList<>();

    @Test void typedSmsWithCachedBearer(@TempDir Path home) throws Exception {
        var store = home.resolve("local.p12");
        var backend = backend(store);
        SSLContext.getDefault(); // Initialize the shared default before the temporary override.
        var previous = System.getProperty("javax.net.ssl.trustStore");
        var password = System.getProperty("javax.net.ssl.trustStorePassword");
        try (var smtp = new SmtpCapture(SmtpCapture.Mode.ACCEPT)) {
            System.setProperty("javax.net.ssl.trustStore", store.toString());
            System.setProperty("javax.net.ssl.trustStorePassword", "fixture");
            // Load the new store on this thread: a reload that races another client can hand it the old certificates.
            TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).init((KeyStore) null);
            backend.start();
            try (var app = start(backend.getAddress().getPort(), smtp.port(), home)) {
                assertThrows(DeliveryPlanner.Invalid.class, () -> send(app, Map.of("x-chth-message-sms-from", "Bad!")));
                assertEquals(0, tokenPosts.get());
                assertEquals(0, messagePosts.get());
                assertEquals(0, slackPosts.get());
                assertEquals(0, smtp.dataCount());
                assertTrue(smtp.envelopeRecipients().isEmpty());

                var mixed = send(app, Map.of());
                assertEquals(List.of("im", "mail", "sms"), mixed.stream().map(DeliveryResult::transport).toList());
                assertEquals(List.of("accepted", "accepted", "accepted"),
                        mixed.stream().map(DeliveryResult::status).toList());
                assertEquals(1, smtp.dataCount());
                assertEquals(1, slackPosts.get());
                var override = Map.of("x-chth-message-transports", "sms", "x-chth-message-sms-from", "Override");
                var partial = send(app, override).getFirst();
                assertEquals("unknown", partial.status());
                assertNull(partial.reference());
                assertEquals(1, tokenPosts.get());
                assertEquals(2, messagePosts.get());
                String original = "Ready \"now\"\n雪";
                assertEquals("Alerts", bodies.getFirst().get("from").stringValue());
                assertEquals("Override", bodies.getLast().get("from").stringValue());
                for (var body : bodies) {
                    assertEquals(original, body.get("messageContent").asString());
                    assertEquals(JSON.readTree("[\"0491570006\",\"+61491570007\"]"), body.get("to"));
                    assertEquals(JSON.readTree("[\"release\",\"test\"]"), body.get("tags"));
                    assertEquals(4, body.size());
                }
                for (var outboundHeaders : headers) {
                    assertEquals("Bearer synthetic", outboundHeaders.getFirst("Authorization"));
                    assertEquals("3.1.0", outboundHeaders.getFirst("Telstra-api-version"));
                    assertEquals("application/json", outboundHeaders.getFirst("Content-Type"));
                    assertEquals("en-au", outboundHeaders.getFirst("Content-Language"));
                    assertEquals("utf-8", outboundHeaders.getFirst("Accept-Charset"));
                    assertFalse(outboundHeaders.containsKey("client_secret"));
                    assertFalse(outboundHeaders.containsKey("x-chth-correlation-id"));
                }

                // A 401 only invalidates the lease. The next call fails at the grant, before submission.
                assertEquals("failed", send(app, override).getFirst().status());
                assertEquals(3, messagePosts.get());
                assertEquals(1, tokenPosts.get());
                assertEquals("failed", send(app, override).getFirst().status());
                assertEquals(3, messagePosts.get());
                assertEquals(2, tokenPosts.get());
                assertEquals(1, smtp.dataCount());
                assertEquals(1, slackPosts.get());
            }
        } finally {
            backend.stop(0);
            restore("javax.net.ssl.trustStore", previous);
            restore("javax.net.ssl.trustStorePassword", password);
        }
    }

    private static void restore(String key, String value) {
        if (value == null) System.clearProperty(key);
        else System.setProperty(key, value);
    }

    private List<DeliveryResult> send(ConfigurableApplicationContext app, Map<String, String> fields) {
        var input = MessageInput.decode(MIXED.getBytes(UTF_8), "application/json");
        var resolved = app.getBean(MessageResolver.class).resolve(input, fields, "request-1");
        var plan = app.getBean(DeliveryPlanner.class).plan(resolved);
        return app.getBean(DeliveryExecutor.class).execute(plan).deliveries();
    }

    private HttpsServer backend(Path store) throws Exception {
        var keytool = Path.of(System.getProperty("java.home"), "bin", "keytool");
        var process = new ProcessBuilder(keytool.toString(), "-genkeypair", "-alias", "local", "-keyalg", "EC",
                "-dname", "CN=loopback", "-ext", "SAN=ip:127.0.0.1", "-keystore", store.toString(),
                "-storetype", "PKCS12", "-storepass", "fixture").start();
        if (!process.waitFor(15, TimeUnit.SECONDS) || process.exitValue() != 0) {
            process.destroyForcibly();
            throw new IOException("Could not create loopback certificate");
        }
        var keys = KeyStore.getInstance(store.toFile(), "fixture".toCharArray());
        var managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        managers.init(keys, "fixture".toCharArray());
        var tls = SSLContext.getInstance("TLS");
        tls.init(managers.getKeyManagers(), null, null);
        var server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(tls));
        server.createContext("/", this::handle);
        return server;
    }

    private void handle(HttpExchange request) throws IOException {
        try (request) {
            if (!"POST".equals(request.getRequestMethod())) {
                request.sendResponseHeaders(405, -1);
                return;
            }
            switch (request.getRequestURI().toString()) {
                case "/token" -> {
                    var form = new String(request.getRequestBody().readAllBytes(), UTF_8);
                    if (tokenPosts.incrementAndGet() == 1 && form.contains("client_secret=test%26secret")
                            && form.contains("scope=messages%3Awrite")) {
                        respond(request, 200, "{\"access_token\":\"synthetic\",\"expires_in\":\"3600\",\"token_type\":\"Bearer\"}");
                    } else respond(request, 401, "{}");
                }
                case "/api/chat.postMessage" -> {
                    slackPosts.incrementAndGet();
                    var body = JSON.readTree(request.getRequestBody());
                    boolean valid = "Bearer slack".equals(request.getRequestHeaders().getFirst("Authorization"))
                            && "C01".equals(body.path("channel").asString()) && !body.has("tags");
                    respond(request, 200, valid ? "{\"ok\":true}" : "{\"ok\":false}");
                }
                case "/messaging/v3/messages" -> {
                    headers.add(request.getRequestHeaders());
                    bodies.add(JSON.readTree(request.getRequestBody()));
                    switch (messagePosts.incrementAndGet()) {
                        case 1 -> respond(request, 201, GROUP);
                        case 2 -> respond(request, 201, """
                                {"status":"queued","to":["0491570006"],"messageId":["a4c56015-91ad-4903-83c9-862b1c191afa"]}
                                """);
                        default -> respond(request, 401, "{}");
                    }
                }
                default -> respond(request, 404, "{}");
            }
        }
    }

    private void respond(HttpExchange request, int status, String json) throws IOException {
        var bytes = json.getBytes(UTF_8);
        request.getResponseHeaders().set("Content-Type", "application/json");
        request.sendResponseHeaders(status, bytes.length);
        request.getResponseBody().write(bytes);
    }

    private ConfigurableApplicationContext start(int port, int smtpPort, Path home) {
        var env = new MockEnvironment();
        var base = "https://127.0.0.1:" + port;
        var transports = "chthonios.service.message.transports.";
        var http = "chthonios.adapter.http.adapters.";
        var mail = "chthonios.adapter.mail.adapters.local.";
        for (var pair : Map.of("sms", "telstra", "im", "slack", "mail", "smtp").entrySet()) {
            String prefix = transports + pair.getKey() + ".";
            env.setProperty(prefix + "default-providers", pair.getValue());
            env.setProperty(prefix + "providers." + pair.getValue() + ".adapter",
                    pair.getKey().equals("mail") ? "local" : pair.getValue());
        }
        env.setProperty(transports + "sms.providers.telstra.defaults.from", "Alerts");
        env.setProperty(transports + "sms.providers.telstra.max-recipients", "5");
        env.setProperty(mail + "host", "127.0.0.1");
        env.setProperty(mail + "port", Integer.toString(smtpPort));
        env.setProperty(mail + "from", "alerts@example.org");
        env.setProperty(http + "slack.base-url", base);
        env.setProperty(http + "slack.base-path", "/api");
        env.setProperty(http + "slack.headers.Authorization", "Bearer slack");
        var sms = http + "telstra.";
        env.setProperty(sms + "base-url", base);
        env.setProperty(sms + "base-path", "/messaging/v3");
        env.setProperty(sms + "headers.Telstra-api-version", "3.1.0");
        env.setProperty(sms + "headers.Accept", "application/json");
        env.setProperty(sms + "headers.Accept-Charset", "utf-8");
        env.setProperty(sms + "headers.Content-Language", "en-au");
        env.setProperty(sms + "authentication.type", "oauth2-client-credentials");
        env.setProperty(sms + "authentication.token-url", base + "/token");
        env.setProperty(sms + "authentication.client-id", "test");
        env.setProperty(sms + "authentication.client-secret", "test&secret");
        env.setProperty(sms + "authentication.scope", "messages:write");
        return new SpringApplicationBuilder(org.chthonios.http.Application.class, org.chthonios.mail.Application.class,
                MessageCatalog.class, MessageResolver.class, DeliveryPlanner.class, DeliveryExecutor.class)
                .environment(env).run(
                "--spring.config.location=classpath:/application-standalone.properties",
                "--spring.profiles.active=standalone", "--server.address=127.0.0.1", "--server.port=0",
                "--management.server.address=127.0.0.1", "--management.server.port=0",
                "--spring.autoconfigure.exclude=org.springframework.boot.ldap.autoconfigure.LdapAutoConfiguration",
                "--spring.artemis.mode=embedded", "--spring.artemis.embedded.persistent=false",
                "--spring.artemis.embedded.data-directory=" + home, "--spring.artemis.embedded.server-id=" + port,
                "--chthonios.home=" + home, "--chthonios.passphrase=test-only", "--chthonios.cluster.passphrase=test-peer",
                "--chthonios.service.health.category=HTTP", "--chthonios.service.versions.audience=deployment",
                "--chthonios.service.replyto.suffix=node.1");
    }
}
