package org.chthonios.core.sdk;

import com.sun.net.httpserver.HttpServer;
import org.apache.camel.Processor;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.impl.DefaultCamelContext;
import org.chthonios.core.model.message.MessageInput;
import org.chthonios.core.model.message.MessageRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.io.support.ResourcePropertySource;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.chthonios.core.bus.Headers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MessagesTest {
    private static final String DIRECT = "direct:PRIVILEGED.QUEUE.SERVICE.MESSAGE.REQ.V1";
    private static final String SUCCESS = """
            {"successful":true,"deliveries":[{"unit":1,"transport":"mail","provider":"primary","status":"accepted"}]}
            """;
    private final JsonMapper json = JsonMapper.builder().build();
    private final MockEnvironment env = new MockEnvironment();

    private Messages client(DefaultCamelContext camel, AnnotationConfigApplicationContext context) {
        context.setEnvironment(env);
        context.register(HttpAddresses.class, MailAddresses.class, ClusterPassphrases.class, Messages.class);
        context.registerBean(ProducerTemplate.class, () -> camel.createProducerTemplate());
        context.refresh();
        return context.getBean(Messages.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"amq", "amq-exclusive-reply-to", "http"})
    void gatewayWaitCoversAllDispatchWaves(String profile) throws IOException {
        env.setActiveProfiles(profile);
        env.setProperty("chthonios.service.replyto.suffix", "test");
        env.getPropertySources().addLast(new ResourcePropertySource("classpath:application-" + profile + ".properties"));
        String option = profile.equals("http") ? "responseTimeout" : "requestTimeout";
        assertEquals("450000", gatewayOptions().get(option));
        env.setProperty("chthonios.service.message.reply-timeout-ms", "600000");
        assertEquals("600000", gatewayOptions().get(option));
    }

    @ParameterizedTest
    @ValueSource(strings = {"amq,standalone", "amq-exclusive-reply-to,standalone", "http,standalone"})
    void standaloneLastResetsRemoteSdkDestinations(String profiles) throws Exception {
        env.setProperty("spring.config.location", "optional:classpath:/");
        env.setProperty("spring.profiles.active", profiles);
        env.setProperty("chthonios.service.replyto.suffix", "test");
        ConfigDataEnvironmentPostProcessor.applyTo(env);
        try (var camel = new DefaultCamelContext(); var context = new AnnotationConfigApplicationContext()) {
            camel.addRoutes(new RouteBuilder() {
                @Override public void configure() {
                    from(DIRECT).setHeader(MESSAGE_STATUS, constant("200")).setBody(constant(SUCCESS));
                }
            });
            camel.start();
            var result = client(camel, context).send("local", Map.of());
            assertTrue(result.getBody().successful());
        }
    }

    private Map<String, String> gatewayOptions() {
        var producer = mock(ProducerTemplate.class);
        var endpoint = new AtomicReference<String>();
        when(producer.request(anyString(), any(Processor.class))).thenAnswer(call -> {
            endpoint.set(call.getArgument(0));
            throw new IllegalStateException("No network");
        });
        var sdk = new Messages(env.getRequiredProperty("chthonios.service.message.queue.uri.sdk"),
                new HttpAddresses(env), env, producer);
        assertThrows(IOException.class, () -> sdk.send("test", Map.of()));
        return HttpAddresses.options(endpoint.get());
    }

    @ParameterizedTest
    @ValueSource(strings = {"amq", "amq-exclusive-reply-to"})
    void serviceQueuesCannotOverlapInEitherOrder(String profile) {
        env.setActiveProfiles(profile);
        env.setProperty("chthonios.service.replyto.suffix", "test");
        String message = "jms:queue:M?replyTo=R";
        for (var inbox : List.of("jms:queue:M", "jms:queue:R", "jms:queue:I?replyTo=M", "jms:queue:I?replyTo=R")) {
            var first = new HttpAddresses(env);
            new Messages(message, first, env, null);
            assertThrows(IllegalArgumentException.class, () -> new Inbox(inbox, first, env, null), inbox);
            var second = new HttpAddresses(env);
            new Inbox(inbox, second, env, null);
            assertThrows(IllegalArgumentException.class, () -> new Messages(message, second, env, null), inbox);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"amq", "amq-exclusive-reply-to"})
    void adapterAndServiceQueuesCannotOverlapInEitherOrder(String profile) {
        env.setActiveProfiles(profile);
        env.setProperty("chthonios.service.replyto.suffix", "test");
        for (String uri : List.of("jms:queue:Q", "jms:queue:R", "jms:queue:M?replyTo=Q", "jms:queue:M?replyTo=R")) {
            var adaptersFirst = new HttpAddresses(env);
            var mail = new MailAddresses(env, adaptersFirst);
            var smtp = mail.server("main", null, "jms:queue:Q?replyTo=R");
            mail.validateLocalQueues(List.of(smtp));
            assertThrows(IllegalArgumentException.class, () -> new Messages(uri, adaptersFirst, env, null), uri);

            var serviceFirst = new HttpAddresses(env);
            new Messages(uri, serviceFirst, env, null);
            var lateMail = new MailAddresses(env, serviceFirst);
            assertThrows(IllegalArgumentException.class, () -> lateMail.validateLocalQueues(List.of(smtp)), uri);

            var httpFirst = new HttpAddresses(env);
            var peer = httpFirst.server("main", null, "jms:queue:S?replyTo=T", "jms:queue:Q?replyTo=R");
            httpFirst.validateLocalQueues(List.of(peer));
            assertThrows(IllegalArgumentException.class, () -> new Inbox(uri, httpFirst, env, null), uri);
            var inboxFirst = new HttpAddresses(env);
            new Inbox(uri, inboxFirst, env, null);
            assertThrows(IllegalArgumentException.class, () -> inboxFirst.validateLocalQueues(List.of(peer)), uri);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"amq", "amq-exclusive-reply-to"})
    void matchingConsumersAndIndependentOverridesRemainValid(String profile) {
        env.setActiveProfiles(profile);
        env.setProperty("chthonios.service.replyto.suffix", "test");
        var addresses = new HttpAddresses(env);
        var service = org.chthonios.core.conf.Properties.MESSAGE_QUEUE;
        addresses.registerServiceQueue(service, "jms:queue:M");
        new Messages("jms:queue:M?replyTo=R", addresses, env, null);
        addresses.registerServiceQueue(service, "jms:queue:Other");
        assertThrows(IllegalArgumentException.class, () -> new Inbox("jms:queue:Other", addresses, env, null));
        assertThrows(IllegalArgumentException.class, () -> new Inbox("jms:queue:R", addresses, env, null));
        new Inbox("jms:queue:I", addresses, env, null);
        addresses.registerServiceQueue(org.chthonios.core.conf.Properties.INBOX_QUEUE, "jms:queue:I");
    }

    @Test
    void rejectsReplyConsumerOnRequestQueue() {
        var addresses = new HttpAddresses(env);
        String uri = "jms:queue:QA?replyToType=Exclusive&replyTo=QA";
        assertThrows(IllegalArgumentException.class, () -> new Messages(uri, addresses, env, null));
        assertDoesNotThrow(() -> new Messages(uri + ".reply", addresses, env, null));
    }

    @Test
    void snapshotsMutableValuesInsideJsonNodes() {
        var labels = new ArrayList<>(List.of("original"));
        var data = json.createObjectNode();
        data.putPOJO("labels", labels);
        var request = new MessageRequest(Map.of("data", data));
        labels.add("changed");
        assertEquals(json.readTree("{\"data\":{\"labels\":[\"original\"]}}"), json.readTree(json.writeValueAsString(request)));
        assertTrue(request.fields().get("data").get("labels").isArray());
    }

    @Test
    void singleEncoding() throws Exception {
        env.setActiveProfiles("standalone");
        var bodies = new ArrayList<String>();
        var headers = new ArrayList<Map<String, Object>>();
        try (var camel = new DefaultCamelContext(); var context = new AnnotationConfigApplicationContext()) {
            camel.addRoutes(new RouteBuilder() {
                public void configure() {
                    from(DIRECT).process(exchange -> {
                        var message = exchange.getMessage();
                        bodies.add(message.getBody(String.class));
                        headers.add(Map.copyOf(message.getHeaders()));
                        message.setHeader("x-chth-message-status", 200);
                        message.setHeader("x-chth-message-errors", "private");
                        message.setBody(SUCCESS);
                    });
                }
            });
            camel.start();
            var sdk = client(camel, context);
            String text = "{\"transports\":{\"mail\":{}}}";
            var reply = sdk.send(text, Map.of("Authorization", "Bearer synthetic", CORRELATION_ID, "trace",
                    "X-Chth-Message-To", "to", "x-chth-message-mail-bcc", "private",
                    CLUSTER_PASSPHRASE, "fake", IAM_AUTH_SUBJECT, "forged", "CamelHttpUri", "elsewhere"));
            var single = reply.getBody();
            assertEquals(1, single.deliveries().size());
            assertEquals("accepted", single.deliveries().getFirst().status());
            assertEquals(Map.of("x-chth-message-status", "200", CORRELATION_ID, "trace"), reply.getHeaders());
            assertEquals(Map.of("x-chth-message-operation", "send", IAM_TOKEN, "synthetic", CORRELATION_ID, "trace",
                    "x-chth-message-to", "to", "x-chth-message-mail-bcc", "private"), headers.getFirst());

            var tree = json.createObjectNode();
            tree.putObject("mail");
            var request = new MessageRequest(Map.of("transports", tree));
            tree.remove("mail");
            ((ObjectNode) request.fields().get("transports")).remove("mail");
            sdk.send(request, Map.of(IAM_TOKEN, "raw"));
            assertNotNull(headers.getLast().get(CORRELATION_ID));
            assertEquals("raw", headers.getLast().get(IAM_TOKEN));
            var textWire = json.readTree(bodies.getFirst());
            var objectWire = json.readTree(bodies.getLast());
            assertTrue(textWire.isString());
            assertEquals(text, textWire.asString());
            assertTrue(objectWire.get("transports").isObject());
            assertEquals(json.readTree(text), objectWire);
            assertThrows(IllegalArgumentException.class, () -> sdk.send((String) null, Map.of()));
            for (var invalid : List.of(Map.of("Authorization", "Bearer one", IAM_TOKEN, "two"),
                    Map.of("X-Chth-Message-To", "one", "x-chth-message-to", "two"),
                    Map.of("x-chth-message-to", "injection\r\n"), Map.of("x-chth-message-status", "200"))) {
                assertThrows(IllegalArgumentException.class, () -> sdk.send(text, invalid));
            }
            assertEquals(2, bodies.size());
        }
        assertThrows(IllegalArgumentException.class, this::duplicateNestedKey);
    }

    private MessageRequest decode(String json) {
        return MessageInput.decode(json.getBytes(UTF_8), "application/json");
    }

    private void duplicateNestedKey() {
        decode("{\"transports\":{\"mail\":{\"to\":[],\"to\":[]}}}");
    }

    @Test
    void rejectsInvalidWireWithoutDisclosingInput() {
        for (var invalid : List.of("null", "[]", "1", "true", "", "{} {}", "{\"private\":",
                "{\"content\":null}", "{\"transports\":{\"mail\":null}}",
                "{\"transports\":{\"mail\":{\"providers\":{\"primary\":{\"to\":null}}}}}")) {
            var error = assertThrows(IllegalArgumentException.class, () -> decode(invalid), invalid);
            assertFalse(error.toString().contains("private"));
            assertNull(error.getCause());
        }
        var data = decode("{\"data\":{\"optional\":null}}").fields().get("data");
        assertTrue(data.get("optional").isNull());
        assertEquals("{}", decode("\"{}\"").fields().get("content").asString());
    }

    @Test
    void publicTextIsLiteralUtf8() {
        String literal = "{\"content\":\"café\"}";
        var request = MessageInput.decode(literal.getBytes(UTF_8), "text/plain; charset=UTF-8");
        assertEquals(literal, request.fields().get("content").asString());
        for (var unsupported : List.of("text/html", "text/plain; charset=latin1", "application/json; charset=utf-16")) {
            assertThrows(IllegalArgumentException.class, () -> MessageInput.decode(literal.getBytes(UTF_8), unsupported));
        }
        assertThrows(IllegalArgumentException.class, () -> MessageInput.decode(new byte[]{(byte) 0xff}, "text/plain"));
    }

    @Test
    void refusalsCarryOnlySafeDescriptorsAndRequireMatchingCorrelation() throws Exception {
        env.setActiveProfiles("in-memory");
        env.getPropertySources().addLast(new ResourcePropertySource("classpath:application-in-memory.properties"));
        try (var camel = new DefaultCamelContext(); var context = new AnnotationConfigApplicationContext()) {
            camel.addRoutes(new RouteBuilder() {
                public void configure() {
                    from(DIRECT).process(exchange -> {
                        var message = exchange.getMessage();
                        String status = message.getHeader(CORRELATION_ID, String.class);
                        message.setHeader(MESSAGE_STATUS, status);
                        if ("200".equals(status)) message.setHeader(CORRELATION_ID, "other");
                        message.setHeader(MESSAGE_ERRORS, "private");
                        message.setBody("200".equals(status) ? SUCCESS : """
                                {"errors":["transports.mail.to: invalid value","private@example.org"]}
                                """);
                    });
                }
            });
            camel.start();
            var sdk = client(camel, context);
            for (String status : List.of("400", "401", "403", "503")) {
                var reply = sdk.send("body", Map.of(CORRELATION_ID, status));
                assertEquals(status, reply.getHeader(MESSAGE_STATUS));
                assertFalse(reply.getBody().successful());
                assertTrue(reply.getBody().deliveries().isEmpty());
                assertFalse(reply.getHeaders().toString().contains("private"));
                if ("400".equals(status)) assertTrue(reply.getHeader(MESSAGE_ERRORS).contains("transports.mail.to"));
            }
            for (String invalid : List.of("200", "invalid")) {
                assertThrows(IllegalStateException.class, () -> sdk.send("body", Map.of(CORRELATION_ID, invalid)));
            }
        }
    }

    @Test
    void onlyTrustedPeerReceivesCredentialsAndNoRetry() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var calls = new AtomicInteger();
        var received = new AtomicReference<com.sun.net.httpserver.Headers>();
        server.createContext("/message/exchange/message", exchange -> {
            try (exchange) {
                calls.incrementAndGet();
                received.set(exchange.getRequestHeaders());
                exchange.sendResponseHeaders(503, -1);
            }
        });
        server.start();
        try (var camel = new DefaultCamelContext(); var context = new AnnotationConfigApplicationContext()) {
            env.setActiveProfiles("http");
            env.getPropertySources().addLast(new ResourcePropertySource("classpath:application-http.properties"));
            env.setProperty("server.port", "0");
            env.setProperty("chthonios.service.http.url", "http://127.0.0.1:${local.server.port:0}");
            env.setProperty("chthonios.cluster.passphrase", "active,old");
            camel.start();
            var sdk = client(camel, context);
            env.setProperty("local.server.port", Integer.toString(server.getAddress().getPort()));
            camel.getRegistry().bind("messageClusterPassphrases", context.getBean("messageClusterPassphrases"));
            assertThrows(IOException.class, () -> sdk.send("body", Map.of(IAM_TOKEN, "synthetic",
                    CLUSTER_PASSPHRASE, "fake", "CamelHttpPath", "/other")));
            assertEquals(1, calls.get());
            assertEquals("active", received.get().getFirst(CLUSTER_PASSPHRASE));
            assertEquals("synthetic", received.get().getFirst(IAM_TOKEN));
        } finally {
            server.stop(0);
        }
    }
}
