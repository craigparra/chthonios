package org.chthonios;

import jakarta.jms.ConnectionFactory;
import jakarta.jms.Session;
import org.apache.camel.CamelContext;
import org.apache.camel.ProducerTemplate;
import org.chthonios.core.model.message.DeliveryReport;
import org.chthonios.core.model.message.DeliveryResult;
import org.chthonios.core.model.message.MessageRequest;
import org.chthonios.core.sdk.Iam;
import org.chthonios.core.sdk.MailAdapters;
import org.chthonios.core.sdk.MailAddresses;
import org.chthonios.core.sdk.Messages;
import org.chthonios.iam.realm.user.PasswordHashes;
import org.chthonios.mail.bus.SmtpCapture;
import org.chthonios.mail.conf.MailCatalog;
import org.chthonios.message.bus.MessageRoutes;
import org.chthonios.message.conf.MessageCatalog;
import org.chthonios.message.spi.MessageProviderFactory;
import org.chthonios.message.spi.MessageTransport;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.TestSocketUtils;
import tools.jackson.databind.json.JsonMapper;

import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.MESSAGE_QUEUE;
import static org.chthonios.mail.bus.SmtpCapture.Mode.ACCEPT;
import static org.junit.jupiter.api.Assertions.*;

@Tag("system")
class MessageDeploymentTest {
    private static final String AUDIENCE = "https://service-message-v1.dev.chthonios.org";
    private static final String CLIENT = "chthonios.service.iam.realms.default.clients[0].";
    private static final String MAIL = "chthonios.service.message.transports.mail.";
    private static final String PROVIDERS = "x-chth-message-mail-providers";
    private static final String TO = "x-chth-message-to";
    private static final String BCC = "x-chth-message-bcc";
    private static final String HIDDEN = "hidden@example.org";
    private static final String ENCODED_CONTROL = "=?UTF-8?Q?Name=0D=0AX-Test=3A_value?= <bad@example.org>";
    private static final String DESTINATION = "recipient@example.org";
    private static final JsonMapper JSON = JsonMapper.shared();
    @TempDir Path home;
    private final int port = TestSocketUtils.findAvailableTcpPort();
    private final String origin = "http://127.0.0.1:" + port;

    private ConfigurableApplicationContext start(String profile, SmtpCapture... captures) {
        // Load only trusted profile files. Do not import ./secret.properties, system or process overrides.
        var env = new MockEnvironment();
        for (String service : List.of("cache", "cli", "datastore", "encryption", "iac", "iam", "jwt")) {
            env.setProperty("chthonios.service." + service + ".api.path", service);
        }
        for (String db : List.of("iam", "iac", "datastore")) {
            env.setProperty("chthonios.service." + db + ".db.jdbc-url",
                    "jdbc:h2:mem:message-" + db + ";INIT=CREATE SCHEMA IF NOT EXISTS " + db + "\\;SET SCHEMA " + db);
        }
        if (captures.length > 0) {
            env.setProperty("chthonios.service.message.default-transports", "mail");
            env.setProperty(MAIL + "default-providers", "primary");
            adapter(env, "primary", "corporate", captures[0].port());
            if (captures.length > 1) {
                adapter(env, "secondary", "internal", captures[1].port());
                adapter(env, "offline", "missing", TestSocketUtils.findAvailableTcpPort());
            }
        }
        // The standalone case boots the entire bundle. The others scan only IAM, mail and gateway packages.
        var application = profile.equals("standalone") ? new SpringApplicationBuilder(Application.class)
                : new SpringApplicationBuilder(org.chthonios.message.Application.class,
                        org.chthonios.iam.Application.class, org.chthonios.mail.Application.class);
        String location = "classpath:/application-standalone.properties,classpath:/application-in-memory.properties";
        if (!profile.equals("standalone")) location += ",classpath:/application-" + profile + ".properties";
        return application.environment(env).run(
                "--spring.config.location=" + location, "--spring.profiles.active=in-memory,standalone," + profile,
                "--spring.mvc.servlet.load-on-startup=1",
                "--spring.main.banner-mode=off", "--server.address=127.0.0.1", "--server.port=" + port,
                "--management.server.address=127.0.0.1", "--management.server.port=0",
                "--spring.ldap.embedded.port=" + TestSocketUtils.findAvailableTcpPort(),
                "--spring.autoconfigure.exclude=org.springframework.boot.ldap.autoconfigure.LdapAutoConfiguration",
                "--spring.artemis.mode=embedded", "--spring.artemis.embedded.persistent=false",
                "--spring.artemis.embedded.data-directory=" + home, "--spring.artemis.embedded.server-id=" + port,
                "--logging.level.org.apache.activemq.audit=OFF", "--camel.component.jms.receive-timeout=100",
                "--chthonios.service.health.category=ALL", "--chthonios.service.versions.audience=deployment",
                "--chthonios.home=" + home, "--chthonios.passphrase=test-only", "--chthonios.cluster.passphrase=test-peer",
                "--chthonios.service.http.url=" + origin, "--chthonios.service.replyto.suffix=node.1",
                "--chthonios.service.iam.base-url=" + origin + "/iam",
                "--chthonios.service.iam.queue.realms.uri.sdk=direct:INTERNAL.QUEUE.SERVICE.IAM.REALMS.REQ.V1",
                "--" + CLIENT + "id=sender", "--" + CLIENT + "secret=" + PasswordHashes.hash("synthetic"),
                "--" + CLIENT + "audiences=" + AUDIENCE, "--" + CLIENT + "scopes=message:send,message:read");
    }

    private void adapter(MockEnvironment env, String provider, String adapter, int port) {
        env.setProperty(MAIL + "providers." + provider + ".type", "smtp");
        env.setProperty(MAIL + "providers." + provider + ".adapter", adapter);
        String prefix = "chthonios.adapter.mail.adapters." + adapter + ".";
        env.setProperty(prefix + "host", "127.0.0.1");
        env.setProperty(prefix + "port", Integer.toString(port));
        env.setProperty(prefix + "from", adapter + "@example.org");
    }

    private String token(ConfigurableApplicationContext app, String scope) throws Exception {
        var reply = app.getBean(Iam.class).call("default", "token", Iam.basic("sender", "synthetic"),
                Map.of("grant_type", "client_credentials", "scope", scope, "resource", AUDIENCE));
        assertEquals(200, reply.status());
        return reply.body().get("access_token").stringValue();
    }

    @Test void installedPluginsDoNotEnableTargetsByDefault() {
        try (var app = start("standalone")) {
            assertTrue(app.getBeansOfType(MessageTransport.class).values().stream()
                    .anyMatch(transport -> transport.name().equals("mail")));
            assertTrue(app.getBeansOfType(MessageProviderFactory.class).values().stream()
                    .anyMatch(factory -> factory.type().equals("smtp")));
            assertTrue(app.getBean(MessageCatalog.class).transports().isEmpty());
            assertTrue(app.getBean(MailCatalog.class).ordered().isEmpty());
        }
    }

    @Test void singleEnvelopeForEachSelectedInstance() throws Exception {
        try (var first = new SmtpCapture(ACCEPT); var second = new SmtpCapture(ACCEPT);
             var app = start("standalone", first, second); var client = HttpClient.newBuilder().proxy(ProxySelector.of(null)).build()) {
            var sender = token(app, "message:send");
            var reader = token(app, "message:read");
            var sdk = app.getBean(Messages.class);
            var request = HttpRequest.newBuilder(URI.create(origin + "/message/send"))
                    .headers("Content-Type", "text/plain", TO, DESTINATION, BCC, HIDDEN,
                            IAM_AUTH_SUBJECT, "forged", "x-chth-message-cc", "copy@example.org")
                    .POST(HttpRequest.BodyPublishers.ofString("private-body"));
            var denied = client.send(request.setHeader("Authorization", Iam.bearer(reader)).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(403, denied.statusCode());
            var bus = app.getBean(ProducerTemplate.class).request("direct:" + MESSAGE_QUEUE, exchange -> {
                var message = exchange.getMessage();
                message.setHeader(IAM_AUTH_SUBJECT, "forged");
                message.setHeader(IAM_AUTH_DETAILS, "{\"scopes\":[\"message:send\"]}");
                message.setHeader(MESSAGE_OPERATION, "send");
                message.setHeader(TO, DESTINATION);
                message.setHeader(BCC, HIDDEN);
                message.setBody("\"private-body\"");
            }).getMessage();
            assertEquals("401", bus.getHeader(MESSAGE_STATUS, String.class));
            assertFalse((bus.getHeaders() + bus.getBody(String.class)).contains(HIDDEN));
            assertEquals(0, first.dataCount() + second.dataCount());

            var response = client.send(request.setHeader("Authorization", Iam.bearer(sender)).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, response.statusCode());
            String wire = response.headers().map() + response.body();
            assertFalse(wire.contains(HIDDEN));
            assertFalse(wire.contains(sender));
            assertFalse(wire.contains("private-body"));
            assertTrue(JSON.readValue(response.body(), DeliveryReport.class).successful());
            assertEquals(1, first.dataCount());
            assertEquals(0, second.dataCount());
            assertEquals(List.of(DESTINATION, "copy@example.org", HIDDEN), first.envelopeRecipients());
            assertNull(first.message().getHeader("Bcc"));
            assertEquals("corporate@example.org", first.message().getFrom()[0].toString());

            var direct = app.getBean(MailAdapters.class).send("corporate", "bad", Map.of(TO, ENCODED_CONTROL));
            assertEquals("400", direct.getHeader(MAIL_STATUS));
            for (var address : List.of("not an address", ENCODED_CONTROL)) {
                var invalid = sdk.send("bad", Map.of(IAM_TOKEN, sender, TO, DESTINATION, PROVIDERS, "primary,secondary",
                        "x-chth-message-mail-secondary-to", address));
                assertEquals("400", invalid.getHeader(MESSAGE_STATUS));
                assertTrue(invalid.getHeader(MESSAGE_ERRORS).contains("providers.secondary"));
                assertEquals(1, first.dataCount());
                assertEquals(0, second.dataCount());
            }

            var fanout = new MessageRequest(Map.of("content", JSON.valueToTree("both"),
                    "from", JSON.valueToTree("caller@example.org"), "to", JSON.valueToTree(List.of(DESTINATION))));
            var both = sdk.send(fanout, Map.of(IAM_TOKEN, sender, PROVIDERS, "secondary,primary",
                    "x-chth-message-mail-secondary-to", "second@example.org", "x-chth-message-reply-to", "reply@example.org",
                    "x-chth-message-subject", "Update", "x-chth-message-html", "true"));
            assertTrue(both.getBody().successful());
            assertEquals(List.of("secondary", "primary"),
                    both.getBody().deliveries().stream().map(DeliveryResult::provider).toList());
            assertEquals(2, first.dataCount());
            assertEquals(1, second.dataCount());
            assertEquals(List.of("second@example.org"), second.envelopeRecipients());
            assertEquals("caller@example.org", second.message().getFrom()[0].toString());
            assertEquals("Update", second.message().getSubject());
            assertEquals("reply@example.org", second.message().getReplyTo()[0].toString());
            assertTrue(second.message().isMimeType("text/html"));

            var missing = sdk.send("files", Map.of(IAM_TOKEN, sender, TO, DESTINATION, ATTACHMENTS_ID, "absent"));
            assertEquals("failed", missing.getBody().deliveries().getFirst().status());
            assertEquals(2, first.dataCount());

            var partial = sdk.send("mixed", Map.of(IAM_TOKEN, sender, TO, DESTINATION, PROVIDERS, "offline,primary"));
            assertFalse(partial.getBody().successful());
            assertEquals(List.of("failed", "accepted"),
                    partial.getBody().deliveries().stream().map(DeliveryResult::status).toList());
            assertEquals(3, first.dataCount());
            assertEquals(1, second.dataCount());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"amq", "amq-exclusive-reply-to", "http"})
    void scopedTokenAcrossGatewayAndMailProfiles(String profile) throws Exception {
        try (var smtp = new SmtpCapture(ACCEPT); var app = start(profile, smtp)) {
            String prefix = profile.equals("http") ? "direct:" : "jms:queue:";
            assertEquals(prefix + MESSAGE_QUEUE, app.getBean(MessageRoutes.class).consumerUri());
            String adapter = app.getBean(MailAddresses.class).resolve("corporate").uri();
            assertTrue(adapter.startsWith(profile.equals("http") ? origin + "/mail/exchange/mail?"
                    : "jms:queue:PRIVILEGED.QUEUE.ADAPTER.MAIL.CORPORATE.REQ.V1"));
            var sdk = app.getBean(Messages.class);
            assertEquals("403", sdk.send("private-body", Map.of(IAM_TOKEN, token(app, "message:read"), TO, DESTINATION))
                    .getHeader(MESSAGE_STATUS));
            var headers = Map.of(IAM_TOKEN, token(app, "message:send"), BCC, HIDDEN, CORRELATION_ID, "profile-1");
            var result = sdk.send("private-body", headers);
            assertEquals("200", result.getHeader(MESSAGE_STATUS));
            assertEquals("profile-1", result.getHeader(CORRELATION_ID));
            assertTrue(result.getBody().successful());
            assertEquals(1, result.getBody().deliveries().size());
            assertEquals(1, smtp.dataCount());
            assertEquals(List.of(HIDDEN), smtp.envelopeRecipients());
            assertFalse((result.getHeaders() + JSON.writeValueAsString(result.getBody())).contains(HIDDEN));
            if (profile.equals("amq")) redeliverOnce(app, sdk, headers, smtp);
        }
    }

    // Make Artemis redeliver one request by rolling back a receive before the gateway can see it.
    private void redeliverOnce(ConfigurableApplicationContext app, Messages sdk, Map<String, String> headers,
                               SmtpCapture smtp) throws Exception {
        var routes = app.getBean(CamelContext.class).getRouteController();
        routes.stopRoute("Message - Send");
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var reply = workers.submit(() -> sdk.send("replayed", headers));
            try (var connection = app.getBean(ConnectionFactory.class).createConnection();
                 var session = connection.createSession(Session.SESSION_TRANSACTED);
                 var consumer = session.createConsumer(session.createQueue(MESSAGE_QUEUE))) {
                connection.start();
                var first = consumer.receive(5000);
                assertNotNull(first);
                assertFalse(first.getJMSRedelivered());
                session.rollback();
                var replay = consumer.receive(5000);
                assertNotNull(replay);
                assertTrue(replay.getJMSRedelivered());
                assertEquals(first.getJMSMessageID(), replay.getJMSMessageID());
                session.rollback();
            } finally {
                routes.startRoute("Message - Send");
            }
            var report = reply.get(10, TimeUnit.SECONDS).getBody();
            assertTrue(report.successful());
            assertEquals(List.of("primary"), report.deliveries().stream().map(DeliveryResult::provider).toList());
            assertEquals(2, smtp.dataCount());
        }
    }
}
