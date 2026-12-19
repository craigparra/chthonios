package org.chthonios.inbox.api;

import com.github.benmanes.caffeine.cache.Cache;
import com.zaxxer.hikari.HikariDataSource;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import jakarta.servlet.Filter;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import org.chthonios.core.model.inbox.InboxPage;
import org.chthonios.core.model.inbox.Notification;
import org.chthonios.core.model.inbox.InboxView;
import org.chthonios.core.sdk.Iam;
import org.chthonios.inbox.Application;
import org.chthonios.inbox.conf.InboxSecurity;
import org.chthonios.inbox.service.InboxService;
import org.chthonios.inbox.store.InboxKey;
import org.chthonios.inbox.store.InboxRetention;
import org.chthonios.inbox.store.InboxStore;
import org.chthonios.inbox.store.Interactions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.util.TestSocketUtils;
import tools.jackson.databind.json.JsonMapper;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.chthonios.inbox.store.InboxKey.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

@Tag("system")
@Isolated
@Timeout(60)
class InboxStreamApiTest {
    private static final InboxKey TEAM = new InboxKey("west", NAMED, "team");
    private static final String STREAM = "/inbox/inboxes/team/stream";
    private static final String SNAPSHOT = STREAM + "?snapshot=true";
    private static final String PERSONAL = "/inbox/me/stream?snapshot=true";
    private static final String READER = "pat-read";
    private static final JsonMapper JSON = JsonMapper.shared();
    private final String secret = Base64.getEncoder().encodeToString(UUID.randomUUID().toString().getBytes(UTF_8));
    @TempDir Path home;

    static class Fixtures {
        volatile boolean revoked;
        volatile boolean pauseBody;
        final CountDownLatch prefixWritten = new CountDownLatch(1);

        // Hold Servlet readiness after the SSE prefix on a real HTTP connection.
        @Bean FilterRegistrationBean<Filter> stalledBody() {
            var registration = new FilterRegistrationBean<Filter>((request, response, chain) -> {
                if (!pauseBody) {
                    chain.doFilter(request, response);
                    return;
                }
                var socket = response.getOutputStream();
                var gate = new ServletOutputStream() {
                    @Override public void write(int value) throws IOException { socket.write(value); }
                    @Override public void write(byte[] bytes, int offset, int length) throws IOException {
                        socket.write(bytes, offset, length);
                        if (new String(bytes, offset, length, UTF_8).contains("data:")) prefixWritten.countDown();
                    }
                    @Override public boolean isReady() {
                        return (!pauseBody || prefixWritten.getCount() > 0) && socket.isReady();
                    }
                    @Override public void setWriteListener(WriteListener listener) { socket.setWriteListener(listener); }
                    @Override public void flush() throws IOException { socket.flush(); }
                };
                chain.doFilter(request, new HttpServletResponseWrapper((HttpServletResponse) response) {
                    @Override public ServletOutputStream getOutputStream() { return gate; }
                });
            });
            registration.setOrder(-10);
            registration.addUrlPatterns("/inbox/*");
            return registration;
        }

        final AtomicInteger readers = new AtomicInteger();
        final AtomicInteger pages = new AtomicInteger();
        volatile CountDownLatch pause;
        volatile UUID holdReplay;
        final CountDownLatch secondPage = new CountDownLatch(1);

        @Bean @Primary Iam localIam() {
            return new Iam() {
                @Override public Reply call(String realm, String op, String auth, Map<String, ?> parameters) {
                    String token = (String) parameters.get("token");
                    long ttl = "pat-short".equals(token) ? 2 : 300;
                    return new Reply(200, JSON.createObjectNode()
                            .put("active", realm.equals("west") && op.equals("introspect") && !"pat-invalid".equals(token))
                            .put("sub", "pat-other".equals(token) ? "bob" : "Alice")
                            .put("exp", Instant.now().getEpochSecond() + ttl).put("aud", "inbox")
                            .put("scope", revoked || "pat-denied".equals(token) ? "iac:read" : "inbox:read"));
                }
            };
        }

        // Pause a real repeatable-read snapshot while another replica changes the shared database.
        @Bean @Primary InboxService observed(InboxStore store, Interactions interactions, InboxRetention.Policy policy) {
            return new InboxService(store, interactions, policy) {
                @Override public Optional<InboxView> get(InboxKey key, String viewer, UUID id) {
                    if (id.equals(holdReplay)) waitForRelease();
                    return super.get(key, viewer, id);
                }

                @Override public InboxPage list(InboxKey key, String viewer, Long before, int limit) {
                    pages.incrementAndGet();
                    if (before != null && pause != null) waitForRelease();
                    return super.list(key, viewer, before, limit);
                }

                private void waitForRelease() {
                    readers.incrementAndGet();
                    secondPage.countDown();
                    try {
                        if (!pause.await(10, TimeUnit.SECONDS)) throw new IllegalStateException();
                    } catch (InterruptedException stopped) {
                        throw new IllegalStateException();
                    } finally {
                        readers.decrementAndGet();
                    }
                }
            };
        }
    }

    private ConfigurableApplicationContext start(int port, String key) {
        return start(port, key, 100);
    }

    private ConfigurableApplicationContext start(int port, String key, int heartbeat) {
        return start(port, key, heartbeat, new MockEnvironment());
    }

    private ConfigurableApplicationContext start(int port, String key, int heartbeat, MockEnvironment env) {
        String prefix = "--chthonios.service.inbox.";
        return new SpringApplicationBuilder(Application.class, Fixtures.class).environment(env).run(
                "--spring.config.location=optional:classpath:/", "--spring.profiles.active=standalone",
                "--spring.main.banner-mode=off", "--server.address=127.0.0.1", "--server.port=" + port,
                "--management.server.address=127.0.0.1", "--management.server.port=0",
                "--chthonios.home=" + home, "--chthonios.service.iam.base-url=http://127.0.0.1:" + port + "/iam",
                prefix + "realms=west", prefix + "audience=inbox", prefix + "client.id=reader",
                prefix + "client.secret=secret", prefix + "named[0].realm=west", prefix + "named[0].name=team",
                prefix + "named[0].readers=Alice,bob", prefix + "stream.snapshot-page-size=1",
                prefix + "stream.buffer-size=2", prefix + "stream.heartbeat-ms=" + heartbeat,
                prefix + "stream.write-timeout-ms=1500", prefix + "stream.cursor-key=" + key);
    }

    private HttpResponse<InputStream> open(HttpClient client, int port, String path, String token, String after)
            throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(10)).header("Accept", "text/event-stream");
        if (token != null) request.header("Authorization", "Bearer " + token);
        if (after != null) request.header("Last-Event-ID", after);
        return client.send(request.build(), HttpResponse.BodyHandlers.ofInputStream());
    }

    private record Event(String type, String id, String data) {}

    private BufferedReader stream(HttpResponse<InputStream> response) {
        assertEquals(200, response.statusCode());
        assertTrue(response.headers().firstValue("Content-Type").orElse("").startsWith("text/event-stream"));
        return new BufferedReader(new InputStreamReader(response.body(), UTF_8));
    }

    private Event next(BufferedReader lines) throws IOException {
        String type = null, id = null, data = null;
        for (String line; (line = lines.readLine()) != null;) {
            if (line.isEmpty() && type != null) {
                assertNotNull(data);
                return new Event(type, id, data);
            }
            if (line.startsWith("event:")) type = line.substring(6).strip();
            if (line.startsWith("id:")) id = line.substring(3).strip();
            if (line.startsWith("data:")) data = line.substring(5).stripLeading();
        }
        return null;
    }

    private void deliver(InboxService service, String content) {
        service.deliver(TEAM, new Notification(content, null, null), "client:sender");
    }

    @Test void reconnectAcrossReplicas() throws Exception {
        int first = TestSocketUtils.findAvailableTcpPort();
        try (var a = start(first, secret); var client = HttpClient.newHttpClient()) {
            int second = TestSocketUtils.findAvailableTcpPort();
            try (var b = start(second, secret)) {
                var service = a.getBean(InboxService.class);
                deliver(service, "older");
                deliver(service, "newer");
                var fixtures = a.getBean(Fixtures.class);
                fixtures.pause = new CountDownLatch(1);
                try (var lines = stream(open(client, first, SNAPSHOT, READER, null))) {
                    var item = next(lines);
                    assertEquals("snapshot.item", item.type());
                    assertNull(item.id());
                    assertTrue(fixtures.secondPage.await(3, TimeUnit.SECONDS));
                }
                var readersAfterDisconnect = fixtures.readers;
                for (int i = 0; i < 100 && readersAfterDisconnect.get() != 0; i++) Thread.sleep(25);
                assertEquals(0, readersAfterDisconnect.get());
                fixtures.pause.countDown();

                String cursor, liveId;
                int snapshotCompletionCount = 0;
                var replica = b.getBean(Fixtures.class);
                replica.pause = new CountDownLatch(1);
                try (var lines = stream(open(client, second, SNAPSHOT, READER, null))) {
                    try {
                        assertTrue(next(lines).data().contains("newer"));
                        assertTrue(replica.secondPage.await(3, TimeUnit.SECONDS));
                        deliver(service, "third");
                    } finally {
                        replica.pause.countDown();
                    }
                    assertTrue(next(lines).data().contains("older"));
                    var completed = next(lines);
                    if ("snapshot.complete".equals(completed.type())) snapshotCompletionCount++;
                    cursor = completed.id();
                    assertNotNull(cursor);
                    assertFalse(cursor.contains("Alice"));
                    var live = next(lines);
                    if ("snapshot.complete".equals(live.type())) snapshotCompletionCount++;
                    assertEquals("message.received", live.type());
                    assertTrue(live.data().contains("third"));
                    liveId = live.id();
                    assertNotNull(liveId);
                    assertEquals(liveId, JSON.readTree(live.data()).get("id").stringValue());
                    assertEquals("third", JSON.readTree(live.data()).at("/view/message/notification/content").stringValue());
                }
                assertEquals(1, snapshotCompletionCount);
                int snapshotsWhenResuming = 0;
                try (var lines = stream(open(client, first, SNAPSHOT, READER, cursor))) {
                    var replay = next(lines);
                    if (replay.type().startsWith("snapshot.")) snapshotsWhenResuming++;
                    assertEquals("message.received", replay.type());
                    assertEquals(liveId, replay.id());
                }
                assertEquals(0, snapshotsWhenResuming);
                try (var lines = stream(open(client, first, STREAM, READER, null))) {
                    deliver(b.getBean(InboxService.class), "fourth");
                    assertTrue(next(lines).data().contains("fourth"));
                }
                assertEquals(400, open(client, second, SNAPSHOT, "pat-other", cursor).statusCode());
                assertEquals(400, open(client, first, SNAPSHOT, "pat-other", liveId).statusCode());
                assertEquals(400, open(client, first, STREAM + "?snapshot=wrong", READER, null).statusCode());
                assertEquals(400, open(client, second, PERSONAL, READER, cursor).statusCode());
                assertEquals(403, open(client, first, STREAM, "pat-denied", cursor).statusCode());
                assertEquals(401, open(client, first, STREAM, null, cursor).statusCode());
                assertEquals(401, open(client, first, STREAM, "pat-invalid", null).statusCode());
                a.getBean(InboxRetention.class).sweep(Instant.now().plus(Duration.ofDays(2)), 50);
                var stale = open(client, second, SNAPSHOT, READER, cursor);
                assertEquals(410, stale.statusCode());
            }
        }
    }

    @Test void closesOnExpiryAndRevokedReadScope() throws Exception {
        int port = TestSocketUtils.findAvailableTcpPort();
        try (var server = start(port, secret); var client = HttpClient.newHttpClient()) {
            try (var lines = stream(open(client, port, PERSONAL, "pat-short", null))) {
                assertEquals("snapshot.complete", next(lines).type());
                boolean closedOnExpiry = next(lines) == null;
                assertTrue(closedOnExpiry);
            }
            assertEquals(401, open(client, port, PERSONAL, "pat-short", null).statusCode());
            try (var lines = stream(open(client, port, STREAM, READER, null))) {
                server.getBean(Fixtures.class).revoked = true;
                // Evict the real verifier's cached PAT now instead of waiting one minute.
                var tokens = ReflectionTestUtils.getField(server.getBean(InboxSecurity.class), "tokens");
                ((Cache<?, ?>) ReflectionTestUtils.getField(tokens, "pats")).invalidateAll();
                deliver(server.getBean(InboxService.class), "withheld");
                assertNull(next(lines));
            }
        }
    }

    @Test void resetsIncompleteSnapshotWhenHistoryIsPruned() throws Exception {
        int port = TestSocketUtils.findAvailableTcpPort();
        try (var server = start(port, secret); var client = HttpClient.newHttpClient()) {
            var service = server.getBean(InboxService.class);
            deliver(service, "one");
            deliver(service, "two");
            var fixtures = server.getBean(Fixtures.class);
            fixtures.pause = new CountDownLatch(1);
            try (var lines = stream(open(client, port, SNAPSHOT, READER, null))) {
                assertEquals("snapshot.item", next(lines).type());
                assertTrue(fixtures.secondPage.await(3, TimeUnit.SECONDS));
                deliver(service, "three");
                server.getBean(InboxRetention.class).sweep(Instant.now().plus(Duration.ofDays(2)), 50);
                fixtures.pause.countDown();
                var event = next(lines);
                if ("snapshot.item".equals(event.type())) event = next(lines);
                assertEquals("reset", event.type());
                assertNull(event.id());
                assertNull(next(lines));
            }
        }
    }

    @Test void expiresDuringBlockedSnapshotWithoutWaitingForHeartbeat() throws Exception {
        int port = TestSocketUtils.findAvailableTcpPort();
        try (var server = start(port, secret, 15000); var client = HttpClient.newHttpClient()) {
            var service = server.getBean(InboxService.class);
            deliver(service, "first");
            deliver(service, "second");
            var fixtures = server.getBean(Fixtures.class);
            fixtures.pause = new CountDownLatch(1);
            try (var lines = stream(open(client, port, SNAPSHOT, "pat-short", null))) {
                assertEquals("snapshot.item", next(lines).type());
                assertTrue(fixtures.secondPage.await(3, TimeUnit.SECONDS));
                for (int i = 0; i < 120 && fixtures.readers.get() != 0; i++) Thread.sleep(25);
                assertEquals(0, fixtures.readers.get());
                assertNull(next(lines));
            } finally {
                fixtures.pause.countDown();
            }
        }
    }

    @Test void rechecksDismissalBeforeWritingBufferedReceipt() throws Exception {
        int port = TestSocketUtils.findAvailableTcpPort();
        try (var server = start(port, secret); var client = HttpClient.newHttpClient()) {
            var service = server.getBean(InboxService.class);
            String cursor;
            try (var lines = stream(open(client, port, SNAPSHOT, READER, null))) {
                cursor = next(lines).id();
            }
            var hidden = service.deliver(TEAM, new Notification("hidden", null, null), "client:sender").id();
            var fixtures = server.getBean(Fixtures.class);
            fixtures.pause = new CountDownLatch(1);
            fixtures.holdReplay = service.deliver(TEAM, new Notification("visible", null, null), "client:sender").id();
            try (var lines = stream(open(client, port, STREAM, READER, cursor))) {
                assertTrue(fixtures.secondPage.await(3, TimeUnit.SECONDS));
                service.act(TEAM, "Alice", hidden, InboxService.Action.DISMISS);
                fixtures.pause.countDown();
                var receipt = next(lines);
                assertEquals("message.received", receipt.type());
                assertTrue(receipt.data().contains("visible"));
                var dismissal = next(lines);
                assertEquals("message.dismissed", dismissal.type());
                assertTrue(dismissal.data().contains(hidden.toString()));
                assertFalse(dismissal.data().contains("hidden"));
            }
        }
    }

    @Test void missingCursorKeyDisablesStreamingOnlyAfterAccessCheck() throws Exception {
        int port = TestSocketUtils.findAvailableTcpPort();
        try (var server = start(port, ""); var client = HttpClient.newHttpClient()) {
            assertEquals(403, open(client, port, STREAM, "pat-denied", null).statusCode());
            assertEquals(503, open(client, port, STREAM, READER, null).statusCode());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void abortsPartialEventOnExpiry(boolean snapshot) throws Exception {
        int port = TestSocketUtils.findAvailableTcpPort();
        try (var server = start(port, secret); var client = HttpClient.newHttpClient()) {
            var fixtures = server.getBean(Fixtures.class);
            fixtures.pauseBody = true;
            var store = server.getBean(InboxStore.class);
            var note = new Notification("never-after-expiry", null, null);
            var expires = Instant.now().plusMillis(900);
            if (snapshot) store.insert(TEAM, note, "client:sender", expires);
            try (var lines = stream(open(client, port, snapshot ? SNAPSHOT : STREAM, READER, null))) {
                if (!snapshot) store.insert(TEAM, note, "client:sender", expires);
                assertTrue(fixtures.prefixWritten.await(2, TimeUnit.SECONDS));
                assertTrue(Instant.now().isBefore(expires));
                Thread.sleep(Duration.between(Instant.now(), expires).plusMillis(50));
                fixtures.pauseBody = false;
                for (String line; (line = lines.readLine()) != null;) {
                    assertFalse(line.contains("never-after-expiry"));
                    assertFalse(line.contains("snapshot.complete"));
                }
            }
        }
    }

    @Test void streamDeadlineDoesNotFollowPooledH2Connection() throws Exception {
        int port = TestSocketUtils.findAvailableTcpPort();
        var env = new MockEnvironment().withProperty("spring.datasource.inbox.maximum-pool-size", "2");
        try (var server = start(port, secret, 100, env); var client = HttpClient.newHttpClient();
             var reserve = server.getBean("inboxDatasource", HikariDataSource.class).getConnection()) {
            // Leave only one connection available after Flyway initializes.
            var pool = server.getBean("inboxDatasource", HikariDataSource.class);
            try (var connection = pool.getConnection(); var statement = connection.createStatement()) {
                assertEquals(0, statement.getQueryTimeout());
            }
            try (var lines = stream(open(client, port, SNAPSHOT, READER, null))) {
                assertEquals("snapshot.complete", next(lines).type());
            }
            try (var connection = pool.getConnection(); var statement = connection.createStatement()) {
                assertEquals(0, statement.getQueryTimeout());
            }
        }
    }

    @Test void releasesBlockedPostgresStatements() throws Exception {
        int port = TestSocketUtils.findAvailableTcpPort();
        try (var db = EmbeddedPostgres.builder().setOverrideWorkingDirectory(home.resolve("bin").toFile())
                .setDataDirectory(home.resolve("data-pg")).setServerConfig("listen_addresses", "127.0.0.1")
                .setServerConfig("log_min_messages", "panic").setServerConfig("log_min_error_statement", "panic")
                .setServerConfig("unix_socket_directories", "").start()) {
            var env = new MockEnvironment()
                    .withProperty("spring.datasource.inbox.jdbc-url", db.getJdbcUrl("postgres", "postgres"))
                    .withProperty("spring.datasource.inbox.username", "postgres")
                    .withProperty("chthonios.service.inbox.stream.query-timeout-seconds", "2");
            try (var server = start(port, secret, 100, env); var client = HttpClient.newHttpClient()) {
                var pool = server.getBean("inboxDatasource", HikariDataSource.class).getHikariPoolMXBean();
                var observer = new JdbcTemplate(db.getPostgresDatabase());
                String waiting = "select count(*) from pg_stat_activity where wait_event_type='Lock' and state='active'";
                deliver(server.getBean(InboxService.class), "one");
                for (String scenario : new String[]{"disconnect", "snapshot", "poll"}) {
                    boolean snapshot = !"poll".equals(scenario);
                    boolean disconnect = "disconnect".equals(scenario);
                    try (var lock = db.getPostgresDatabase().getConnection(); var statement = lock.createStatement()) {
                        lock.setAutoCommit(false);
                        statement.execute(snapshot ? "lock inbox_message in access exclusive mode"
                                : "lock inbox_event in access exclusive mode");
                        long started = System.nanoTime();
                        try (var lines = stream(open(client, port, snapshot ? SNAPSHOT : STREAM, READER, null))) {
                            for (int i = 0; i < 80 && observer.queryForObject(waiting, Integer.class) == 0; i++)
                                Thread.sleep(25);
                            assertEquals(1, observer.queryForObject(waiting, Integer.class));
                            assertEquals(1, pool.getActiveConnections());
                            // Test both direct cancellation and the fallback deadline inside and outside a transaction.
                            if (disconnect) lines.close();
                            for (int i = 0; i < 120 && pool.getActiveConnections() != 0; i++) Thread.sleep(25);
                            assertEquals(0, pool.getActiveConnections());
                            assertEquals(0, observer.queryForObject(waiting, Integer.class));
                            if (disconnect) {
                                assertTrue(System.nanoTime() - started < TimeUnit.MILLISECONDS.toNanos(1500),
                                        "Disconnect should cancel before the two-second query deadline");
                            } else {
                                assertNull(next(lines));
                            }
                        } finally {
                            lock.rollback();
                        }
                    }
                }
                try (var lock = db.getPostgresDatabase().getConnection(); var statement = lock.createStatement()) {
                    lock.setAutoCommit(false);
                    statement.execute("lock inbox in access exclusive mode");
                    try {
                        assertEquals(503, open(client, port, STREAM, READER, null).statusCode());
                        assertEquals(0, pool.getActiveConnections());
                    } finally {
                        lock.rollback();
                    }
                }
                // Unrelated work through the same template can still take longer than the stream deadline.
                var jdbc = server.getBean("inboxJdbcTemplate", JdbcTemplate.class);
                assertEquals(42, jdbc.queryForObject("select 42 from pg_sleep(2.2)", Integer.class));
            }
        }
    }

    @Test void stopsReadingWhenSocketDoesNotDrain() throws Exception {
        int port = TestSocketUtils.findAvailableTcpPort();
        try (var server = start(port, secret); var socket = new Socket()) {
            var service = server.getBean(InboxService.class);
            var fixtures = server.getBean(Fixtures.class);
            String payload = "x".repeat(64000);
            for (int i = 0; i < 192; ++i) deliver(service, payload);
            socket.setReceiveBufferSize(1024);
            socket.connect(new InetSocketAddress("127.0.0.1", port));
            socket.getOutputStream().write(("GET " + SNAPSHOT + " HTTP/1.1\r\nHost: localhost\r\n"
                    + "Authorization: Bearer " + READER + "\r\nConnection: close\r\n\r\n").getBytes(UTF_8));
            for (int i = 0; i < 100 && fixtures.pages.get() < 3; ++i) Thread.sleep(25);
            assertTrue(fixtures.pages.get() >= 3);
            Thread.sleep(2500);
            int read = fixtures.pages.get();
            assertTrue(read < 192);
            socket.setSoTimeout(4000);
            long drained = socket.getInputStream().transferTo(java.io.OutputStream.nullOutputStream());
            assertTrue(drained < 192L * payload.length());
            assertEquals(read, fixtures.pages.get());
        }
    }
}
