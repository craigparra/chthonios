package org.chthonios.mail.bus;

import jakarta.mail.Multipart;
import jakarta.mail.internet.InternetAddress;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.impl.DefaultCamelContext;
import org.chthonios.core.bus.AttachmentsProcessor;
import org.chthonios.core.model.mail.MailRequest;
import org.chthonios.core.model.mail.MailResult;
import org.chthonios.core.sdk.Attachments;
import org.chthonios.core.sdk.ClusterPassphrases;
import org.chthonios.core.sdk.MailAdapters;
import org.chthonios.core.sdk.MailAddresses;
import org.chthonios.mail.conf.MailCatalog;
import org.chthonios.mail.conf.MailProperties;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static jakarta.mail.Message.RecipientType.CC;
import static jakarta.mail.Message.RecipientType.TO;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.mail.bus.SmtpCapture.Mode.*;
import static org.junit.jupiter.api.Assertions.*;

class SmtpSenderTest {
    private final JsonMapper json = JsonMapper.builder().build();
    private final MockEnvironment env = new MockEnvironment();
    private final List<String> lookups = new ArrayList<>();
    private boolean cacheUnavailable;
    private final Map<String, byte[]> files = new HashMap<>();

    private void declare(String name, SmtpCapture smtp, String from) {
        String key = "chthonios.adapter.mail.adapters." + name + ".";
        env.setActiveProfiles("standalone");
        env.setProperty(key + "host", "127.0.0.1");
        env.setProperty(key + "port", Integer.toString(smtp.port()));
        if (from != null) env.setProperty(key + "from", from);
    }

    private MailAdapters install(DefaultCamelContext context) throws Exception {
        var addresses = new MailAddresses(env);
        var producer = context.createProducerTemplate();
        var cache = new Attachments() {
            @Override protected String getRemoteUri() { return "direct:cache"; }
        };
        cache.setProducer(producer);
        cache.setObjectMapper(json);
        var processor = new AttachmentsProcessor();
        processor.setAttachments(cache);
        context.addRoutes(new RouteBuilder() {
            @Override public void configure() {
                from("direct:cache").process(exchange -> {
                    var message = exchange.getMessage();
                    lookups.add(message.getHeader(CACHE_NAMESPACE) + ":" + message.getHeader(CORRELATION_ID)
                            + ":" + message.getHeader(CACHE_OPERATION));
                    if (cacheUnavailable) {
                        message.setHeader(EXCEPTION, "CacheException");
                        message.setHeader(EXCEPTION_MESSAGE, "secret backend details");
                        return;
                    }
                    var body = new HashMap<String, String>();
                    files.forEach((name, bytes) -> body.put(name, Base64.getEncoder().encodeToString(bytes)));
                    message.setBody(json.writeValueAsString(body));
                });
            }
        });
        context.addRoutes(new MailRoutes(new MailCatalog(env, addresses), processor, new SmtpSender()));
        context.start();
        return new MailAdapters(addresses, producer, json, new ClusterPassphrases(env));
    }

    @Test
    void captureEnvelopeAndParts() throws Exception {
        byte[] source = {65, 10, 66, 13, 10, 67};
        files.put("notes.txt", source);
        try (var first = new SmtpCapture(ACCEPT); var second = new SmtpCapture(ACCEPT);
             var context = new DefaultCamelContext()) {
            declare("one", first, "default@example.org");
            declare("two", second, "other@example.org");
            var sdk = install(context);
            var request = new MailRequest(List.of("to@example.org"), List.of("copy@example.org"),
                    List.of("hidden@example.org", "to@example.org"), "sender@example.org", "reply@example.org",
                    "Café", "<p>雪</p>", true, "group");
            var result = sdk.send("one", request, Map.of(CORRELATION_ID, "id1"));
            assertEquals("200", result.getHeader(MAIL_STATUS));
            assertEquals("accepted", result.getBody().status());
            assertEquals(1, first.dataCount());
            var rcpt = first.recipients;
            assertTrue(rcpt.contains("hidden@example.org"));
            assertEquals(List.of("to@example.org", "copy@example.org", "hidden@example.org"), rcpt);
            assertEquals(List.of("sender@example.org"), first.senders);
            var mime = first.message();
            assertNull(mime.getHeader("Bcc"));
            assertEquals("sender@example.org", mime.getFrom()[0].toString());
            assertEquals("reply@example.org", mime.getReplyTo()[0].toString());
            assertEquals("to@example.org", mime.getRecipients(TO)[0].toString());
            assertEquals("copy@example.org", mime.getRecipients(CC)[0].toString());
            assertEquals("Café", mime.getSubject());
            var parts = (Multipart) mime.getContent();
            assertEquals(2, parts.getCount());
            assertTrue(parts.getBodyPart(0).isMimeType("text/html"));
            assertEquals("<p>雪</p>", parts.getBodyPart(0).getContent());
            assertEquals("notes.txt", parts.getBodyPart(1).getFileName());
            assertTrue(parts.getBodyPart(1).isMimeType("text/plain"));
            assertArrayEquals(source, parts.getBodyPart(1).getInputStream().readAllBytes());

            var headers = Map.of(CORRELATION_ID, "id2", ATTACHMENTS_ID, "group",
                    "X-Chth-Message-To", "other@example.org", "X-Chth-Message-Mail-To", "to@example.org");
            String text = "{\"literal\":true}";
            var reply = sdk.get("two").send(text, headers);
            assertEquals("accepted", reply.getBody().status());
            assertEquals(List.of("other@example.org"), second.senders);
            assertEquals(List.of("to@example.org"), second.recipients);
            var plain = (Multipart) second.message().getContent();
            assertTrue(plain.getBodyPart(0).isMimeType("text/plain"));
            assertEquals(text, plain.getBodyPart(0).getContent());
            byte[] secondAttachment = plain.getBodyPart(1).getInputStream().readAllBytes();
            assertArrayEquals(source, secondAttachment);
            files.clear();
            assertEquals("failed", sdk.send("two", text, headers).getBody().status());
            assertEquals(1, second.connections.get());
            assertEquals(List.of("group:id1:" + CACHE_OPERATION_MAP, "group:id2:" + CACHE_OPERATION_MAP,
                    "group:id2:" + CACHE_OPERATION_MAP), lookups);
        }
    }

    @Test
    void preservesLocalPartCaseAndDeduplicatesOnlyDomainsInTheEnvelope() throws Exception {
        try (var smtp = new SmtpCapture(ACCEPT); var context = new DefaultCamelContext()) {
            declare("one", smtp, "system@example.org");
            var request = new MailRequest(List.of("Alice@example.org", "alice@example.org"), List.of(),
                    List.of("Alice@EXAMPLE.ORG", "alice@Example.Org"), null, null, null, "text", false, null);

            assertEquals("accepted", install(context).send("one", request, Map.of()).getBody().status());
            assertEquals(List.of("Alice@example.org", "alice@example.org"), smtp.recipients);
            var to = smtp.message().getRecipients(TO);
            assertEquals(2, to.length);
            assertEquals("Alice@example.org", to[0].toString());
            assertEquals("alice@example.org", to[1].toString());
        }
    }

    @Test
    void preservesOverlappingToAndCcHeadersWithOneEnvelopeRecipient() throws Exception {
        try (var smtp = new SmtpCapture(ACCEPT); var context = new DefaultCamelContext()) {
            declare("one", smtp, "system@example.org");
            var request = new MailRequest(List.of("both@example.org"), List.of("both@example.org"),
                    List.of(), null, null, null, "text", false, null);

            assertEquals("accepted", install(context).send("one", request, Map.of()).getBody().status());
            assertEquals(List.of("both@example.org"), smtp.recipients);
            var mime = smtp.message();
            assertEquals("both@example.org", mime.getHeader("To", null));
            assertEquals("both@example.org", mime.getHeader("Cc", null));
        }
    }

    @Test
    void refusesInvalidWireInputBeforeCacheOrSmtpAndScrubsReplies() throws Exception {
        try (var smtp = new SmtpCapture(ACCEPT); var context = new DefaultCamelContext()) {
            declare("one", smtp, null);
            install(context);
            var producer = context.createProducerTemplate();
            String uri = new MailAddresses(env).resolve("one").uri();
            for (String body : List.of("\"missing sender\"", "{\"from\":\"a@example.org\",\"content\":\"x\",\"content\":\"y\"}",
                    "{\"from\":\"a@example.org\",\"content\":\"x\"} true",
                    "{\"from\":\"a@example.org\\r\\nBcc: bad@example.org\",\"content\":\"x\"}")) {
                var reply = producer.request(uri, exchange -> {
                    var input = exchange.getMessage();
                    input.setHeader("X-Chth-Correlation-Id", "id");
                    input.setHeader("X-Chth-Message-Mail-Bcc", "hidden@example.org");
                    input.setHeader(ATTACHMENTS_ID, "private-group");
                    input.setHeader("Authorization", "Bearer token");
                    input.setBody(body);
                });
                var output = reply.getMessage();
                assertNull(reply.getException());
                assertEquals(Set.of(CORRELATION_ID, MAIL_STATUS), output.getHeaders().keySet());
                assertEquals("id", output.getHeader(CORRELATION_ID));
                assertEquals("400", output.getHeader(MAIL_STATUS, String.class));
                var wire = output.getBody(String.class);
                assertEquals("failed", json.readValue(wire, MailResult.class).status());
                String exposed = wire + reply.getProperties();
                for (String marker : List.of("example.org", "private-group", "token", "Exception")) {
                    assertFalse(exposed.contains(marker));
                }
            }
            assertTrue(lookups.isEmpty());
            assertEquals(0, smtp.connections.get());
        }
    }

    @Test
    void usesDeploymentCredentialsAndDiscardsUntrustedHeaders() throws Exception {
        try (var smtp = new SmtpCapture(REQUIRE_AUTH); var context = new DefaultCamelContext()) {
            declare("one", smtp, "system@example.org");
            env.setProperty("chthonios.adapter.mail.adapters.one.username", "relay-user");
            env.setProperty("chthonios.adapter.mail.adapters.one.password", "relay-password");
            install(context);
            var uri = new MailAddresses(env).resolve("one").uri();
            var reply = context.createProducerTemplate().request(uri, exchange -> {
                var input = exchange.getMessage();
                input.setHeader(CORRELATION_ID, "auth");
                input.setHeader("X-Chth-Message-Mail-Bcc", "hidden@example.org");
                input.setHeader("Authorization", "Bearer token");
                input.setHeader("To", "injected@example.org");
                input.setHeader("X-Mailer", "untrusted");
                exchange.setProperty("bcc", "hidden@example.org");
                input.setBody("\"hello\"");
            });
            assertTrue(smtp.authenticated);
            assertEquals(List.of("hidden@example.org"), smtp.recipients);
            var mime = smtp.message();
            assertNull(mime.getHeader("Bcc"));
            assertNull(mime.getHeader("To"));
            assertNull(mime.getHeader("Authorization"));
            assertNull(mime.getHeader("X-Mailer"));
            assertTrue(mime.isMimeType("text/plain"));
            assertEquals("hello", mime.getContent().toString().strip());
            var output = reply.getMessage();
            assertEquals(Set.of(CORRELATION_ID, MAIL_STATUS), output.getHeaders().keySet());
            String wire = output.getBody(String.class);
            assertEquals("accepted", json.readValue(wire, MailResult.class).status());
            for (String marker : List.of("example.org", "Bearer", "relay-user", "relay-password")) {
                assertFalse((wire + reply.getAllProperties()).contains(marker));
            }
        }
    }

    @Test
    void internationalMailboxesRequireNegotiatedSmtpUtf8() throws Exception {
        try (var supported = new SmtpCapture(SUPPORT_UTF8); var unsupported = new SmtpCapture(ACCEPT);
             var context = new DefaultCamelContext()) {
            declare("one", supported, "équipe@example.org");
            declare("two", unsupported, "relay@example.org");
            var sdk = install(context);
            var headers = Map.of(MESSAGE_PREFIX + "to", "用户@example.org");
            assertEquals("accepted", sdk.send("one", "text", headers).getBody().status());
            assertTrue(supported.smtpUtf8);
            assertEquals(List.of("équipe@example.org"), supported.senders);
            assertEquals(List.of("用户@example.org"), supported.recipients);
            assertTrue(new String(supported.data.getFirst(), UTF_8)
                    .contains("To: 用户@example.org"));
            assertEquals("failed", sdk.send("two", "text", headers).getBody().status());
            assertTrue(unsupported.senders.isEmpty());
            assertEquals("accepted", sdk.send("two", "text",
                    Map.of(MESSAGE_PREFIX + "to", "Félix <felix@example.org>")).getBody().status());
            assertEquals("Félix", ((InternetAddress) unsupported.message().getRecipients(TO)[0])
                    .getPersonal());
        }
    }

    @Test
    void rejectsDecodedDisplayNameLineBreaks() throws Exception {
        try (var smtp = new SmtpCapture(ACCEPT); var context = new DefaultCamelContext()) {
            declare("one", smtp, "relay@example.org");
            var reply = install(context).send("one", "text", Map.of(ATTACHMENTS_ID, "group", MESSAGE_PREFIX + "to",
                    "=?UTF-8?Q?Name=0D=0AX-Test=3A_value?= <recipient@example.org>"));
            assertEquals("400", reply.getHeader(MAIL_STATUS));
            assertTrue(lookups.isEmpty());
            assertEquals("failed", reply.getBody().status());
            assertEquals(0, smtp.connections.get());
        }
    }

    @Test
    void unavailableCacheRefusesSubmissionBeforeSmtp() throws Exception {
        try (var smtp = new SmtpCapture(ACCEPT); var context = new DefaultCamelContext()) {
            declare("one", smtp, "system@example.org");
            cacheUnavailable = true;
            var reply = install(context).send("one", "text", Map.of(MESSAGE_PREFIX + "to", "a@example.org",
                    CORRELATION_ID, "lookup", ATTACHMENTS_ID, "group"));
            assertEquals("503", reply.getHeader(MAIL_STATUS));
            assertEquals("failed", reply.getBody().status());
            assertFalse(json.writeValueAsString(reply.getBody()).contains("secret"));
            assertEquals(1, lookups.size());
            assertEquals(0, smtp.connections.get());
        }
    }

    @Test
    void distinguishesDefiniteRefusalFromLostAcceptanceWithoutReplaying() throws Exception {
        try (var refused = new SmtpCapture(REFUSE_SECOND); var lost = new SmtpCapture(LOSE_REPLY);
             var rejected = new SmtpCapture(REFUSE_DATA)) {
            var partial = submit(refused, false, false);
            assertNotEquals("accepted", partial.status());
            assertEquals("failed", partial.status());
            assertEquals(2, refused.recipients.size());
            assertEquals(0, refused.dataCount());
            assertFalse(json.writeValueAsString(partial).contains("secret"));
            var lostReply = submit(lost, false, false);
            assertEquals("unknown", lostReply.status());
            assertEquals(1, lost.dataCount());
            assertEquals(1, lost.connections.get());
            assertEquals("failed", submit(rejected, false, false).status());
            assertEquals(1, rejected.dataCount());
        }
    }

    @Test
    void neverFallsBackToPlaintextOrUnauthenticatedSending() throws Exception {
        try (var tlsRefused = new SmtpCapture(ADVERTISE_TLS); var unsupported = new SmtpCapture(ACCEPT)) {
            assertEquals("failed", submit(tlsRefused, true, false).status());
            assertTrue(tlsRefused.starttls);
            assertEquals(0, tlsRefused.dataCount());
            assertEquals("failed", submit(unsupported, true, false).status());
            assertEquals("failed", submit(unsupported, false, true).status());
            assertTrue(unsupported.senders.isEmpty());
        }
    }

    private MailResult submit(SmtpCapture smtp, boolean tls, boolean auth) throws Exception {
        var adapter = new MailProperties("one", "one", "one", "direct:one", "127.0.0.1", smtp.port(),
                tls, auth ? "user" : null, auth ? "password" : null, null);
        var request = new MailRequest(List.of("a@example.org", "b@example.org"), null, null, "sender@example.org",
                null, null, "text", false, null);
        return new SmtpSender().submit(adapter, new MailEnvelope(request), null);
    }
}
