package org.chthonios.inbox.api;

import org.apache.camel.ProducerTemplate;
import org.chthonios.core.model.inbox.InboxReceipt;
import org.chthonios.core.model.inbox.InboxView;
import org.chthonios.core.model.inbox.Notification;
import org.chthonios.core.sdk.Iam;
import org.chthonios.core.sdk.Inbox;
import org.chthonios.inbox.Application;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.TestSocketUtils;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.chthonios.core.bus.Headers.*;
import static org.junit.jupiter.api.Assertions.*;

@Isolated
class InboxApiTest {
    private static final JsonMapper JSON = JsonMapper.shared();
    private static final String SEND = "/inbox/deliver";
    private static final String PEER = "/inbox/exchange/inbox";
    private static final String TEAM = "/inbox/inboxes/me/messages";
    private static final String ME = "/inbox/me/messages";
    private static final String WIRE = """
            {"target":"me","message":{"content":"hello","data":{"source":"unverified"}}}
            """;
    private static final Notification NOTE = new Notification("private", "status", null);
    private static final String SENDER = "pat-sender";
    private static final String READER = "pat-reader";
    private static final String OWNER = "pat-owner";
    private static final String KEY = "peer-key";
    @TempDir Path home;
    private final int port = TestSocketUtils.findAvailableTcpPort();
    private final String origin = "http://127.0.0.1:" + port;

    static class Fixtures {
        @Bean @Primary Iam localIam() {
            return new Iam() {
                @Override public Reply call(String realm, String op, String auth, Map<String, ?> parameters) {
                    String token = (String) parameters.get("token");
                    if (!realm.equals(token.endsWith("-east") ? "east" : "west")
                            || !op.equals("introspect") || !Iam.basic("reader", "secret").equals(auth)) {
                        return new Reply(200, JSON.createObjectNode().put("active", false));
                    }
                    String subject = switch (token) {
                        case SENDER, "pat-sender-east", "pat-other", "pat-no-scope" -> "client:inbox-sender";
                        case OWNER -> "bob";
                        case "pat-ack-only" -> "carol";
                        case "pat-ack" -> "dan";
                        case READER, "pat-reader-east", "pat-read-only" -> "Alice";
                        default -> "";
                    };
                    String scopes = switch (token) {
                        case "pat-no-scope" -> "iac:write";
                        case "pat-read-only" -> "inbox:read";
                        default -> subject.startsWith("client:") ? "inbox:deliver" : "inbox:read inbox:ack";
                    };
                    return new Reply(200, JSON.createObjectNode().put("active", !subject.isEmpty())
                            .put("sub", subject).put("exp", System.currentTimeMillis() / 1000 + 300)
                            .put("aud", token.equals("pat-other") ? "other" : "inbox").put("scope", scopes));
                }
            };
        }
    }

    private ConfigurableApplicationContext start(String profiles, boolean named) {
        var env = new MockEnvironment();
        String prefix = "chthonios.service.inbox.";
        if (named) {
            env.setProperty(prefix + "named[0].realm", "west");
            env.setProperty(prefix + "named[0].name", "me");
            env.setProperty(prefix + "named[0].owners", "bob");
            env.setProperty(prefix + "named[0].readers", "Alice,dan");
            env.setProperty(prefix + "named[0].acknowledgers", "carol,dan");
            env.setProperty(prefix + "named[0].senders", "client:inbox-sender");
            env.setProperty(prefix + "named[1].realm", "east");
            env.setProperty(prefix + "named[1].name", "me");
            env.setProperty(prefix + "named[1].readers", "Alice");
        }
        return new SpringApplicationBuilder(Application.class, Fixtures.class).environment(env).run(
                "--spring.config.location=optional:classpath:/", "--spring.profiles.active=" + profiles,
                "--spring.main.banner-mode=off", "--server.address=127.0.0.1", "--server.port=" + port,
                "--management.server.address=127.0.0.1", "--management.server.port=0",
                "--spring.artemis.embedded.data-directory=" + home, "--chthonios.home=" + home,
                "--chthonios.service.replyto.suffix=node.1", "--chthonios.cluster.passphrase=" + KEY,
                "--chthonios.service.http.url=" + origin, "--chthonios.service.iam.base-url=" + origin + "/iam",
                "--" + prefix + "realms=west,east", "--" + prefix + "audience=inbox",
                "--" + prefix + "client.id=reader", "--" + prefix + "client.secret=secret",
                "--" + prefix + "personal[0].realm=west", "--" + prefix + "personal[0].subjects=Alice",
                "--" + prefix + "personal[0].senders=client:inbox-sender");
    }

    private HttpResponse<String> request(String path, String token, String body, String... extra) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(origin + path)).header("Content-Type", "application/json")
                .header(CORRELATION_ID, "trace").header(IAM_AUTH_SUBJECT, "forged")
                .header(IAM_AUTH_DETAILS, "{\"subject\":\"forged\",\"scopes\":[\"inbox:deliver\"]}");
        if (token != null) request.header("Authorization", "Bearer " + token);
        if (extra.length > 0) request.headers(extra);
        if (body != null) request.POST(HttpRequest.BodyPublishers.ofString(body));
        try (var client = HttpClient.newHttpClient()) {
            var result = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
            assertFalse((result.headers().map() + result.body()).contains("forged"));
            return result;
        }
    }

    @Test void authorizeTargetsAndReads() throws Exception {
        String path;
        try (var server = start("http", true)) {
            var sdk = server.getBean(Inbox.class);
            var delivered = request(SEND, SENDER, WIRE);
            assertEquals(200, delivered.statusCode());
            var receipt = JSON.readValue(delivered.body(), InboxReceipt.class);
            path = TEAM + "/" + receipt.id();
            var fetched = JSON.readValue(request(path, READER, null).body(), InboxView.class);
            assertEquals(receipt.id(), fetched.message().id());
            assertEquals("client:inbox-sender", fetched.message().source());
            var denials = List.of(request(SEND, null, WIRE).statusCode(),
                    request(SEND, "pat-other", WIRE).statusCode(),
                    Integer.parseInt(sdk.deliver("me", NOTE, Map.of(IAM_TOKEN, "pat-sender-east")).getHeader(INBOX_STATUS)),
                    request(path + "/acknowledge", READER, "").statusCode(),
                    request(path, "pat-reader-east", null).statusCode());
            assertEquals(List.of(401,403,403,403,404), denials);
            assertEquals(403, request(path + "/acknowledge", "pat-ack-only", "").statusCode());
            assertEquals(403, request(SEND, "pat-no-scope", WIRE).statusCode());
            assertEquals(403, request(SEND, SENDER, WIRE.replace("\"me\"", "\"unknown\"")).statusCode());
            for (String target : List.of("user:alice", "user:east:Alice", "user:bob")) {
                assertEquals("403", sdk.deliver(target, NOTE, Map.of(IAM_TOKEN, SENDER)).getHeader(INBOX_STATUS));
            }
            var jdbc = server.getBean("inboxJdbcTemplate", JdbcTemplate.class);
            int unauthorizedWrites = jdbc.queryForObject("select count(*) from inbox_event", Integer.class) - 1;
            assertEquals(0, unauthorizedWrites);
            assertEquals(1, jdbc.queryForObject("select count(*) from inbox", Integer.class));
            var command = JSON.createObjectNode().put("target", "named:me").put("id", receipt.id().toString());
            var ack = sdk.call("acknowledge", command, Map.of(IAM_TOKEN, OWNER));
            assertEquals("bob", ack.getBody().at("/acknowledgment/actor").stringValue());
            assertEquals(200, request(path + "/dismiss", READER, "").statusCode());
            assertEquals(0, JSON.readTree(request(TEAM, READER, null).body()).get("messages").size());
            assertEquals(1, JSON.readTree(request(TEAM, OWNER, null).body()).get("messages").size());
            assertEquals(200, request(path + "/restore", READER, "").statusCode());
            assertEquals(200, request(path + "/seen", READER, "").statusCode());
        }
        try (var ignored = start("standalone", false)) {
            assertEquals(403, request(path, READER, null).statusCode());
        }
        try (var ignored = start("standalone", true)) {
            assertEquals(200, request(path, READER, null).statusCode());
        }
    }

    @Test void paginatesOnlyAfterAuthenticationAndHonorsNamedAcknowledgers() throws Exception {
        try (var server = start("standalone", true)) {
            var sdk = server.getBean(Inbox.class);
            var sender = Map.of(IAM_TOKEN, SENDER);
            var older = sdk.deliver("me", NOTE, sender).getBody().id();
            var newer = sdk.deliver("me", NOTE, sender).getBody().id();
            var first = JSON.readTree(request(TEAM + "?limit=1", READER, null).body());
            assertEquals(1, first.get("messages").size());
            assertEquals(newer.toString(), first.at("/messages/0/message/id").stringValue());
            var second = JSON.readTree(request(TEAM + "?limit=1&before=" + first.get("nextBefore"), READER, null).body());
            assertEquals(older.toString(), second.at("/messages/0/message/id").stringValue());
            var ack = request(TEAM + "/" + older + "/acknowledge", "pat-ack", "");
            assertEquals("dan", JSON.readTree(ack.body()).at("/acknowledgment/actor").stringValue());
            assertEquals(400, request(TEAM + "?limit=501", READER, null).statusCode());
            assertEquals(400, request(TEAM + "?limit=1&limit=2", READER, null).statusCode());
            assertEquals(401, request(TEAM + "?limit=invalid", null, null).statusCode());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"http", "http,standalone", "amq", "amq-exclusive-reply-to"})
    void deliversBeforeFirstSignInAndScopesPersonalReads(String profiles) throws Exception {
        try (var server = start(profiles, true)) {
            var sdk = server.getBean(Inbox.class);
            var sender = Map.of("Authorization", "Bearer " + SENDER, CORRELATION_ID, "test");
            var reply = sdk.deliver("user:Alice", NOTE, sender);
            assertEquals(Map.of(INBOX_STATUS, "200", CORRELATION_ID, "test"), reply.getHeaders());
            var id = reply.getBody().id().toString();
            var path = ME + "/" + id;
            assertEquals(404, request(path, OWNER, null).statusCode());
            assertEquals(404, request(path, "pat-reader-east", null).statusCode());
            assertEquals(404, request(TEAM + "/" + id, READER, null).statusCode());
            assertEquals(403, request(path + "/acknowledge", "pat-read-only", "").statusCode());
            assertEquals(200, request(path + "/acknowledge", READER, "").statusCode());
            var reader = Map.of(IAM_TOKEN, READER);
            var command = JSON.createObjectNode().put("target", "me").put("id", id);
            assertEquals(id, sdk.call("get", command, reader).getBody().at("/message/id").stringValue());
            assertEquals("403", sdk.call("get", command, sender).getHeader(INBOX_STATUS));
            assertEquals("401", sdk.call("get", command, Map.of(IAM_AUTH_SUBJECT, "Alice")).getHeader(INBOX_STATUS));
            assertEquals("200", sdk.call("dismiss", command, reader).getHeader(INBOX_STATUS));
            assertEquals(0, sdk.call("list", JSON.createObjectNode().put("target", "me"), reader)
                    .getBody().get("messages").size());
        }
    }

    @Test void peerAndDirectCannotForgeIdentityOrRedirectCommands() throws Exception {
        try (var server = start("http", true)) {
            assertEquals(401, request(PEER, null, WIRE, IAM_TOKEN, SENDER,
                    CLUSTER_PASSPHRASE, "wrong", INBOX_OPERATION, "deliver").statusCode());
            var peer = request(PEER, null, WIRE, CLUSTER_PASSPHRASE, KEY, INBOX_OPERATION, "deliver");
            assertEquals(200, peer.statusCode());
            assertEquals("401", peer.headers().firstValue(INBOX_STATUS).orElseThrow());
            var exchange = server.getBean(ProducerTemplate.class).request(
                    "direct:PRIVILEGED.QUEUE.SERVICE.INBOX.REQ.V1", input -> {
                        var message = input.getMessage();
                        message.setHeader(IAM_AUTH_SUBJECT, "client:inbox-sender");
                        message.setHeader(CORRELATION_ID, "trace");
                        message.setHeader(INBOX_OPERATION, "deliver");
                        message.setBody(WIRE);
                    });
            assertEquals(Map.of(CORRELATION_ID, "trace", INBOX_STATUS, "401"), exchange.getMessage().getHeaders());
            for (String invalid : List.of(WIRE.replace("\"target\"", "\"target\":\"first\",\"target\""),
                    WIRE.replace("\"message\"", "\"realm\":\"east\",\"message\""), WIRE + "{}")) {
                assertEquals(400, request(SEND, SENDER, invalid).statusCode());
            }
            assertEquals(400, request(SEND, SENDER, WIRE, IAM_TOKEN, SENDER).statusCode());
        }
    }

    @Test void rejectsNulInNotificationTextBeforeWriting() throws Exception {
        try (var server = start("standalone", true)) {
            for (var invalid : List.of(WIRE.replace("hello", "hello\\u0000world"),
                    WIRE.replace("\"data\"", "\"subject\":\"hello\\u0000world\",\"data\""))) {
                assertEquals(400, request(SEND, SENDER, invalid).statusCode());
            }
            var jdbc = server.getBean("inboxJdbcTemplate", JdbcTemplate.class);
            assertEquals(0, jdbc.queryForObject("select count(*) from inbox_event", Integer.class));
        }
    }

    @Test void rejectsOversizedNotificationsBeforeWriting() throws Exception {
        try (var server = start("standalone", true)) {
            // {"content":""} adds 14 bytes to the UTF-8 text.
            String exact = "é".repeat(32761);
            String wire = "{\"target\":\"me\",\"message\":{\"content\":\"" + exact + "\"}}";
            assertEquals(200, request(SEND, SENDER, wire).statusCode());
            var oversized = request(SEND, SENDER, wire.replace(exact, exact + "a"));
            assertEquals(400, oversized.statusCode());
            assertEquals("{}", oversized.body());
            var jdbc = server.getBean("inboxJdbcTemplate", JdbcTemplate.class);
            assertEquals(1, jdbc.queryForObject("select count(*) from inbox_event", Integer.class));
        }
    }
}
