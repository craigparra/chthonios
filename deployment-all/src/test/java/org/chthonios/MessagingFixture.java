package org.chthonios;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import org.chthonios.core.model.message.DeliveryResult;
import org.chthonios.core.model.message.MessageRequest;
import org.chthonios.core.sdk.Iam;
import org.chthonios.core.sdk.Messages;
import org.chthonios.iam.realm.user.PasswordHashes;
import org.chthonios.mail.bus.SmtpCapture;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.TestSocketUtils;
import tools.jackson.databind.json.JsonMapper;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.chthonios.core.bus.Headers.*;
import static org.junit.jupiter.api.Assertions.*;

/** One contract for direct, temporary JMS, exclusive JMS and authenticated HTTP hops. */
final class MessagingFixture implements AutoCloseable {
    private static final String TEXT = "Ready \"now\"\n雪";
    private static final String MESSAGE = "https://service-message-v1.dev.chthonios.org";
    private static final String INBOX = "https://service-inbox-v1.dev.chthonios.org";
    private static final JsonMapper JSON = JsonMapper.shared();
    private final Path home;
    final Path store;
    private final SmtpCapture smtp;
    private final HttpsServer telstra;
    private final HttpServer slack;
    private final AtomicInteger calls = new AtomicInteger();
    private final AtomicInteger validPosts = new AtomicInteger();
    private final Map<String, Integer> ports = new HashMap<>();
    private final String peer = UUID.randomUUID().toString();

    MessagingFixture(Path home, Path store) throws Exception {
        this.home = home;
        this.store = store;
        telstra = backend(store);
        telstra.start();
        try {
            slack = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException failed) {
            telstra.stop(0);
            throw failed;
        }
        slack.setExecutor(Thread::startVirtualThread);
        slack.createContext("/", this::handle);
        slack.start();
        try {
            smtp = new SmtpCapture(SmtpCapture.Mode.ACCEPT);
        } catch (IOException failed) {
            slack.stop(0);
            telstra.stop(0);
            throw failed;
        }
    }

    static int port() { return TestSocketUtils.findAvailableTcpPort(); }

    private String origin(String service) {
        return "http://127.0.0.1:" + ports.computeIfAbsent(service, ignored -> port());
    }

    static ConfigurableApplicationContext bundle(Path home, MessagingFixture fixture) {
        int listener = port();
        var config = common(home, listener, "all");
        if (fixture != null) {
            for (var name : List.of("iam", "message", "inbox", "mail", "http")) fixture.ports.put(name, listener);
            fixture.grants(config);
            for (var name : List.of("message", "inbox", "mail", "http")) fixture.configure(config, name);
        }
        // The bundle test owns the lifecycle. Do not leave a Camel main controller waiting for a signal.
        config.setProperty("camel.main.run-controller", "false");
        config.setProperty("spring.artemis.mode", "embedded");
        config.setProperty("spring.artemis.embedded.persistent", "false");
        config.setProperty("spring.artemis.embedded.data-directory", home.toString());
        config.setProperty("spring.artemis.embedded.server-id", Integer.toString(listener));
        return start(Application.class, config, "standalone");
    }

    ConfigurableApplicationContext issuer(String profile, String broker) {
        var config = service("iam", profile, broker);
        grants(config);
        return start(org.chthonios.iam.Application.class, config, profile);
    }

    private static ConfigurableApplicationContext start(Class<?> application, Properties settings, String profile) {
        String locations = "classpath:/application-in-memory.properties,classpath:/application-" + profile + ".properties";
        String profiles = profile;
        if (profile.equals("standalone")) profiles = "in-memory,standalone";
        var env = new MockEnvironment();
        settings.forEach((key, value) -> env.setProperty(key.toString(), value.toString()));
        for (String service : List.of("cache", "cli", "datastore", "encryption", "iac", "iam", "jwt")) {
            env.setProperty("chthonios.service." + service + ".api.path", service);
        }
        for (String db : List.of("iam", "iac", "datastore")) {
            env.setProperty("chthonios.service." + db + ".db.jdbc-url", "jdbc:h2:mem:" + UUID.randomUUID()
                    + ";INIT=CREATE SCHEMA IF NOT EXISTS " + db + "\\;SET SCHEMA " + db);
        }
        return new SpringApplicationBuilder(application).environment(env).run("--spring.config.location=" + locations,
                "--spring.profiles.active=" + profiles, "--spring.ldap.embedded.port=" + port(),
                "--spring.autoconfigure.exclude=org.springframework.boot.ldap.autoconfigure.LdapAutoConfiguration");
    }

    private static Properties common(Path home, int port, String name) {
        var config = new Properties();
        config.setProperty("server.address", "127.0.0.1");
        config.setProperty("server.port", Integer.toString(port));
        config.setProperty("management.server.address", "127.0.0.1");
        config.setProperty("management.server.port", "0");
        config.setProperty("spring.mvc.servlet.load-on-startup", "1");
        config.setProperty("spring.main.banner-mode", "off");
        config.setProperty("server.shutdown", "immediate");
        config.setProperty("logging.level.org.apache.activemq.audit", "OFF");
        config.setProperty("logging.level.root", "WARN");
        config.setProperty("camel.component.jms.receive-timeout", "100");
        config.setProperty("camel.component.jms.concurrent-consumers", "1");
        config.setProperty("camel.component.jms.max-concurrent-consumers", "2");
        config.setProperty("chthonios.home", home.toString());
        config.setProperty("chthonios.passphrase", "test-only");
        config.setProperty("chthonios.service.health.category", name);
        config.setProperty("chthonios.service.versions.audience", name);
        config.setProperty("chthonios.service.replyto.suffix", name + ".1");
        return config;
    }

    Properties service(String name, String profile, String broker) {
        var config = common(home.resolve(name), ports.computeIfAbsent(name, ignored -> port()), name);
        config.setProperty("spring.profiles.active", profile);
        config.setProperty("spring.artemis.mode", "native");
        config.setProperty("spring.artemis.broker-url", broker);
        config.setProperty("chthonios.cluster.passphrase", peer);
        config.setProperty("chthonios.service.iam.base-url", origin("iam") + "/iam");
        if (profile.equals("http")) {
            config.setProperty("chthonios.service.http.url", origin("http"));
            for (var api : List.of("message", "inbox", "iam")) {
                config.setProperty("chthonios.service." + api + ".http.url", origin(api) + "/" + api);
            }
            config.setProperty("chthonios.adapter.mail.clients.local.sdk-uri", origin("mail") + "/mail/exchange/mail");
        }
        // During mvn package, Surefire may supply plain reactor JARs without application.properties.
        if (name.equals("inbox")) {
            config.setProperty("spring.datasource.inbox.jdbc-url", "jdbc:h2:mem:inbox");
            config.setProperty("spring.datasource.inbox.username", "sa");
        }
        configure(config, name);
        return config;
    }

    private void grants(Properties config) {
        config.setProperty("chthonios.service.iam.base-url", origin("iam") + "/iam");
        config.setProperty("chthonios.service.iam.keys.passphrase", peer);
        String realm = "chthonios.service.iam.realms.default.";
        config.setProperty(realm + "sources", "file,db");
        config.setProperty(realm + "users[0].username", "Alice");
        config.setProperty(realm + "users[0].password", PasswordHashes.hash("account-only"));
        config.setProperty(realm + "grants[0].user", "Alice");
        config.setProperty(realm + "grants[0].audience", INBOX);
        config.setProperty(realm + "grants[0].scopes", "inbox:read");
        client(config, realm + "clients[0].", "release", "release-only", MESSAGE, "message:send");
        client(config, realm + "clients[1].", "inbox-sender", "sender-only", INBOX, "inbox:deliver");
    }

    private static void client(Properties config, String key, String id, String secret, String audience, String scope) {
        config.setProperty(key + "id", id);
        config.setProperty(key + "secret", PasswordHashes.hash(secret));
        config.setProperty(key + "audiences", audience);
        config.setProperty(key + "scopes", scope);
    }

    private void configure(Properties config, String name) {
        switch (name) {
            case "message" -> {
                config.setProperty("chthonios.service.name.message", "service-message");
                config.setProperty("camel.main.name", "camel-context");
                config.setProperty("camel.main.run-controller", "true");
                var root = "chthonios.service.message.";
                config.setProperty(root + "inbox-clients[0].realm", "default");
                config.setProperty(root + "inbox-clients[0].id", "inbox-sender");
                config.setProperty(root + "inbox-clients[0].secret", "sender-only");
                var routes = root + "transports.";
                config.setProperty(routes + "mail.providers.smtp.adapter", "local");
                for (var workspace : List.of("east", "west")) {
                    var prefix = routes + "im.providers." + workspace + ".";
                    config.setProperty(prefix + "type", "slack");
                    config.setProperty(prefix + "adapter", workspace);
                }
                config.setProperty(routes + "sms.providers.telstra.adapter", "telstra");
                config.setProperty(routes + "sms.providers.telstra.defaults.from", "Alerts");
                config.setProperty(routes + "inbox.providers.native.type", "chthonios");
                config.setProperty(routes + "inbox.providers.native.realm", "default");
                config.setProperty(routes + "inbox.providers.native.client", "inbox-sender");
                config.setProperty(routes + "mail.default-providers", "smtp");
                config.setProperty(routes + "sms.default-providers", "telstra");
                config.setProperty(routes + "inbox.default-providers", "native");
            }
            case "inbox" -> {
                var root = "chthonios.service.inbox.";
                config.setProperty(root + "stream.heartbeat-ms", "250");
                config.setProperty(root + "stream.cursor-key", Base64.getEncoder().encodeToString(
                        UUID.randomUUID().toString().getBytes(UTF_8)));
                config.setProperty(root + "personal[0].realm", "default");
                config.setProperty(root + "personal[0].subjects", "Alice");
                config.setProperty(root + "personal[0].senders", "client:inbox-sender");
            }
            case "mail" -> {
                var mail = "chthonios.adapter.mail.adapters.local.";
                config.setProperty(mail + "host", "127.0.0.1");
                config.setProperty(mail + "port", Integer.toString(smtp.port()));
                config.setProperty(mail + "from", "alerts@example.org");
            }
            case "http" -> {
                var root = "chthonios.adapter.http.adapters.";
                var base = "https://127.0.0.1:" + telstra.getAddress().getPort();
                for (var workspace : List.of("east", "west")) {
                    var key = root + workspace + ".";
                    config.setProperty(key + "base-url", "http://127.0.0.1:" + slack.getAddress().getPort());
                    config.setProperty(key + "base-path", "/" + workspace);
                    config.setProperty(key + "headers.Authorization", "Bearer " + workspace);
                }
                var sms = root + "telstra.";
                config.setProperty(sms + "base-url", base);
                config.setProperty(sms + "base-path", "/messaging/v3");
                config.setProperty(sms + "authentication.type", "oauth2-client-credentials");
                config.setProperty(sms + "authentication.token-url", base + "/token");
                config.setProperty(sms + "authentication.client-id", "fixture");
                config.setProperty(sms + "authentication.client-secret", "fixture-only");
                config.setProperty(sms + "authentication.scope", "messages:write");
            }
        }
    }

    private static String token(Iam iam, String user, String secret, String resource, String scope) throws Exception {
        var response = iam.call("default", "token", Iam.basic(user, secret),
                Map.of("grant_type", "client_credentials", "resource", resource, "scope", scope));
        assertEquals(200, response.status());
        return response.body().get("access_token").stringValue();
    }

    void exercise(ConfigurableApplicationContext caller) throws Exception {
        var iam = caller.getBean(Iam.class);
        var sender = token(iam, "release", "release-only", MESSAGE, "message:send");
        var reader = token(iam, "Alice", "account-only", INBOX, "inbox:read");
        var gateway = caller.getBean(Messages.class);
        var fields = new HashMap<>(Map.of(IAM_TOKEN, sender, CORRELATION_ID, "release-42",
                "x-chth-message-transports", "mail,im,sms,inbox", "x-chth-message-im-providers", "east,west",
                "x-chth-message-mail-to", "ops@example.org", "x-chth-message-im-to", "C01",
                "x-chth-message-sms-to", "0491570006", "x-chth-message-inbox-to", "user:Alice"));

        try (var client = HttpClient.newBuilder().proxy(ProxySelector.of(null)).build()) {
            if (caller.getEnvironment().matchesProfiles("http")) {
                for (var service : List.of("message", "inbox", "mail", "http")) {
                    var path = origin(service) + "/" + service + "/exchange/" + service;
                    var forged = HttpRequest.newBuilder(URI.create(path)).timeout(Duration.ofSeconds(10))
                            .header(CLUSTER_PASSPHRASE, "invalid").POST(HttpRequest.BodyPublishers.ofString("{}")).build();
                    assertEquals(401, client.send(forged, HttpResponse.BodyHandlers.discarding()).statusCode(), service);
                }
            }
            assertEquals(403, messages(client, sender).statusCode());
            assertEquals("403", gateway.send(TEXT, Map.of(IAM_TOKEN, reader)).getHeader(MESSAGE_STATUS));
            String after = event(client, reader, null, "snapshot.complete", null);

            fields.put("x-chth-message-inbox-to", "user:");
            var invalid = gateway.send(TEXT, fields);
            assertEquals("400", invalid.getHeader(MESSAGE_STATUS));
            assertTrue(invalid.getHeader(MESSAGE_ERRORS).contains("inbox"));

            fields.put("x-chth-message-inbox-to", "user:Alice");
            for (String field : List.of("content", "subject")) {
                var transports = JSON.createObjectNode();
                transports.putObject("inbox").put(field, "hello\0world");
                var request = new MessageRequest(Map.of("content", JSON.valueToTree(TEXT), "transports", transports));
                var refused = gateway.send(request, fields);
                assertEquals("400", refused.getHeader(MESSAGE_STATUS));
                assertTrue(refused.getHeader(MESSAGE_ERRORS).contains("inbox"));
            }
            var empty = messages(client, reader);
            assertEquals(200, empty.statusCode());
            assertEquals(0, calls.get() + smtp.dataCount() + JSON.readTree(empty.body()).required("messages").size());

            var result = gateway.send(TEXT, fields);
            assertEquals("200", result.getHeader(MESSAGE_STATUS));
            assertEquals("release-42", result.getHeader(CORRELATION_ID));
            var report = result.getBody();
            assertEquals(5, report.deliveries().size());
            assertFalse(report.successful());
            assertEquals(List.of("smtp", "east", "west", "telstra", "native"),
                    report.deliveries().stream().map(DeliveryResult::provider).toList());
            assertEquals(List.of("accepted", "accepted", "failed", "unknown", "accepted"),
                    report.deliveries().stream().map(DeliveryResult::status).toList(),
                    () -> "Backend requests " + calls.get() + ", validated " + validPosts.get());
            assertEquals(1, smtp.dataCount());
            assertEquals(4, calls.get());
            assertEquals(4, validPosts.get());
            var receipts = report.deliveries().stream().filter(d -> d.transport().equals("inbox")).toList();
            assertEquals(1, receipts.size());
            var id = UUID.fromString(receipts.getFirst().reference()).toString();
            var live = event(client, reader, after, "message.received", id);
            assertNotEquals(after, live);
            // A second receive event would precede this change when resuming after the first.
            var seen = HttpRequest.newBuilder(URI.create(origin("inbox") + "/inbox/me/messages/" + id + "/seen"))
                    .timeout(Duration.ofSeconds(10)).header("Authorization", Iam.bearer(reader))
                    .POST(HttpRequest.BodyPublishers.noBody()).build();
            assertEquals(200, client.send(seen, HttpResponse.BodyHandlers.discarding()).statusCode());
            assertNotEquals(live, event(client, reader, live, "message.seen", id));
            var page = JSON.readTree(messages(client, reader).body()).required("messages");
            assertEquals(1, page.size());
            assertEquals(id, page.get(0).path("message").path("id").asString());
        }
    }

    private HttpResponse<String> messages(HttpClient client, String reader) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(origin("inbox") + "/inbox/me/messages"))
                .timeout(Duration.ofSeconds(10)).header("Authorization", Iam.bearer(reader)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private String event(HttpClient client, String reader, String after, String expected, String receipt) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(origin("inbox") + "/inbox/me/stream?snapshot=true"))
                .timeout(Duration.ofSeconds(10)).headers("Authorization", Iam.bearer(reader), "Accept", "text/event-stream");
        if (after != null) request.header("Last-Event-ID", after);
        var response = client.send(request.build(), HttpResponse.BodyHandlers.ofInputStream());
        try (var input = response.body()) {
            assertEquals(200, response.statusCode());
            return assertTimeoutPreemptively(Duration.ofSeconds(10), () ->
                    readEvent(new BufferedReader(new InputStreamReader(input, UTF_8)), expected, receipt));
        }
    }

    private String readEvent(BufferedReader lines, String expected, String receipt) throws IOException {
        String id = null, type = null, data = null;
        for (String line; (line = lines.readLine()) != null;) {
            if (line.startsWith("id:")) id = line.substring(3).strip();
            if (line.startsWith("event:")) type = line.substring(6).strip();
            if (line.startsWith("data:")) data = line.substring(5);
            if (!line.isEmpty() || type == null) continue;
            assertEquals(expected, type);
            assertNotNull(id);
            if (receipt != null) {
                var change = JSON.readTree(data);
                assertEquals(receipt, change.required("messageId").asString());
                var message = change.required("view").required("message");
                assertEquals("client:inbox-sender", message.required("source").asString());
                assertTrue(TEXT.equals(message.required("notification").required("content").asString()));
            }
            return id;
        }
        return fail("Stream ended before event");
    }

    static Path certificate(Path home) throws Exception {
        var store = home.resolve("local.p12");
        var keytool = Path.of(System.getProperty("java.home"), "bin", "keytool");
        var builder = new ProcessBuilder(keytool.toString(), "-genkeypair", "-alias", "local", "-keyalg", "EC",
                "-dname", "CN=loopback", "-ext", "SAN=ip:127.0.0.1", "-keystore", store.toString(),
                "-storetype", "PKCS12", "-storepass", "fixture").directory(home.toFile());
        builder.environment().clear();
        var process = builder.start();
        if (!process.waitFor(15, TimeUnit.SECONDS) || process.exitValue() != 0) {
            process.destroyForcibly();
            throw new IOException("Could not create loopback certificate");
        }
        return store;
    }

    private HttpsServer backend(Path store) throws Exception {
        var keys = KeyStore.getInstance(store.toFile(), "fixture".toCharArray());
        var managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        managers.init(keys, "fixture".toCharArray());
        var tls = SSLContext.getInstance("TLS");
        tls.init(managers.getKeyManagers(), null, null);
        var server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(tls));
        server.setExecutor(Thread::startVirtualThread);
        server.createContext("/", this::handle);
        return server;
    }

    private void handle(HttpExchange request) throws IOException {
        try (request) {
            calls.incrementAndGet();
            var path = request.getRequestURI().getPath();
            var bearer = request.getRequestHeaders().getFirst("Authorization");
            var body = new String(request.getRequestBody().readAllBytes(), UTF_8);
            if (!"POST".equals(request.getRequestMethod())) {
                request.sendResponseHeaders(405, -1);
            } else if (path.equals("/token") && body.contains("scope=messages%3Awrite")) {
                validPosts.incrementAndGet();
                respond(request, "{\"access_token\":\"test-only\",\"token_type\":\"Bearer\",\"expires_in\":3600}");
            } else if (path.equals("/messaging/v3/messages") && "Bearer test-only".equals(bearer)
                    && TEXT.equals(JSON.readTree(body).path("messageContent").asString())) {
                validPosts.incrementAndGet();
                // Simulate a lost response after the vendor received the SMS.
                return;
            } else if ((path.equals("/east/chat.postMessage") || path.equals("/west/chat.postMessage"))
                    && TEXT.equals(JSON.readTree(body).path("text").asString())
                    && ("Bearer " + path.split("/")[1]).equals(bearer)) {
                validPosts.incrementAndGet();
                respond(request, path.startsWith("/east/") ? "{\"ok\":true}" : "{\"ok\":false}");
            } else request.sendResponseHeaders(400, -1);
        }
    }

    private void respond(HttpExchange request, String json) throws IOException {
        var bytes = json.getBytes(UTF_8);
        request.getResponseHeaders().set("Content-Type", "application/json");
        request.sendResponseHeaders(200, bytes.length);
        request.getResponseBody().write(bytes);
    }

    @Override public void close() throws Exception {
        slack.stop(0);
        telstra.stop(0);
        smtp.close();
    }
}
