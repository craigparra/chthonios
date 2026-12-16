package org.chthonios.http.bus;

import org.chthonios.core.model.HttpEncoding;
import org.chthonios.core.model.HttpRequestContext;
import org.chthonios.core.model.HttpResponseContext;
import org.chthonios.core.sdk.HttpAddresses;
import org.chthonios.http.conf.AdapterCatalog;
import org.chthonios.http.conf.AdapterDefinition;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.env.MockEnvironment;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPOutputStream;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.chthonios.http.bus.BackendFixture.*;
import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(OutputCaptureExtension.class)
class BackendHttpTest {
    private static final String PREFIX = "chthonios.adapter.http.adapters.";
    private final BackendFixture server = new BackendFixture();
    private final BackendHttp http = new BackendHttp();

    BackendHttpTest() throws IOException {}

    @AfterEach void close() {
        http.close();
        server.close();
    }

    private AdapterDefinition adapter(String name, String... properties) {
        var env = new MockEnvironment().withProperty(PREFIX + name + ".base-url", server.origin());
        for (int i = 0; i < properties.length; i += 2)
            env.setProperty(PREFIX + name + "." + properties[i], properties[i + 1]);
        return new AdapterCatalog(env, new HttpAddresses(env)).require(name);
    }

    private HttpRequestContext get(String path) {
        return new HttpRequestContext(null, null, null, path, null);
    }

    private byte[] gzip(byte[] bytes) throws IOException {
        var output = new ByteArrayOutputStream();
        try (var gzip = new GZIPOutputStream(output)) { gzip.write(bytes); }
        return output.toByteArray();
    }

    private byte[] base64Bytes(HttpResponseContext response) {
        assertEquals(HttpEncoding.BASE64, response.encoding());
        return Base64.getDecoder().decode(response.body().stringValue());
    }

    @Test void unicodePathsMatchAndReachBackendAsUtf8Escapes() {
        var backend = adapter("one", "base-path", "/café", "overrides[0].path", "/tasks/中%2f😀/update",
                "overrides[0].base-path", "/特");
        for (String path : List.of("tasks/中%2f😀/update", "/tasks/%E4%B8%AD%2f%F0%9F%98%80/update")) {
            assertEquals(200, http.execute(backend, get(path)).status());
            assertEquals("/%E7%89%B9/tasks/%E4%B8%AD%2f%F0%9F%98%80/update",
                    server.request(server.count() - 1).uri().toString());
        }
        assertEquals(200, http.execute(backend, get("/e\u0301")).status());
        assertEquals("/caf%C3%A9/e%CC%81", server.request(2).uri().toString());
    }

    @Test void malformedUnicodeNeverReachesBackend() {
        var backend = adapter("one");
        assertAll(
                () -> invalid(backend, get("/tasks/\ud800/update")),
                () -> invalid(backend, new HttpRequestContext(null, Map.of("q", "\udc00"), null, "/", null)),
                () -> assertEquals(0, server.count()));
    }

    private void invalid(AdapterDefinition backend, HttpRequestContext request) {
        var result = http.execute(backend, request);
        assertNotNull(result.failure());
        assertEquals("INVALID_REQUEST", result.failure().code());
    }

    @Test void unsupportedHeaderValuesNeverReachBackend() {
        var backend = adapter("one");
        assertAll(
                () -> invalid(backend, new HttpRequestContext(Map.of("X-Note", "日本"), null, null, "/", null)),
                () -> invalid(backend, new HttpRequestContext(null, null, null, "/",
                        "text/plain; name=日本", null, null, null)),
                () -> assertEquals(0, server.count()));
        var latin = new HttpRequestContext(Map.of("X-Note", "café"), null, null, "/", null);
        assertEquals(200, http.execute(backend, latin).status());
        assertEquals("café", server.request(0).headers().getFirst("X-Note"));
    }

    @Test void mandatoryRequestCodingDoesNotSuppressResponseCoding() throws IOException {
        var backend = adapter("one", "overrides[0].path", "/upload", "overrides[0].headers.Content-Encoding", "gzip");
        var bytes = gzip("true".getBytes(UTF_8));
        server.respond(exchange -> {
            exchange.getResponseHeaders().set("Content-Encoding", "gzip");
            reply(exchange, 200, "application/json", bytes);
        });
        var decoded = http.execute(backend, get("/read"));
        assertEquals(HttpEncoding.JSON, decoded.encoding());
        assertTrue(decoded.body().booleanValue());
        assertTrue(header(decoded, "Content-Encoding").isEmpty());
        var request = new HttpRequestContext(null, null, null, "/read", null, null, HttpEncoding.BASE64, null);
        var raw = http.execute(backend, request);
        assertArrayEquals(bytes, base64Bytes(raw));
        assertEquals(List.of("gzip"), header(raw, "Content-Encoding"));
        server.respond(exchange -> {
            exchange.getResponseHeaders().set("Connection", "Keep-Alive, CONTENT-encoding");
            exchange.getResponseHeaders().set("Content-Encoding", "gzip");
            reply(exchange, 200, "application/json", bytes);
        });
        assertTrue(header(http.execute(backend, request), "Content-Encoding").isEmpty());
    }

    @Test void realVendorShapes() throws IOException {
        var gitlab = adapter("gitlab", "base-path", "/api/v4", "headers.PRIVATE-TOKEN", "token-marker",
                "overrides[0].path", "/graphql", "overrides[0].base-path", "/api",
                "overrides[0].headers.Authorization", "Bearer gitlab");
        var jira = adapter("jira", "base-path", "/rest/api/3", "headers.Authorization", "Basic jira",
                "overrides[0].path", "/graphql", "overrides[0].base-path", "/gateway/api");
        var snow = adapter("servicenow", "base-path", "/api", "headers.Authorization", "Basic snow",
                "headers.Accept", "application/json");
        var slack = adapter("slack", "base-path", "/api", "headers.Authorization", "Bearer slack");

        var graph = new HttpRequestContext(Map.of("Content-Type", "application/json"), Map.of("q", "a b+&é"),
                "POST", "/graphql", "{\"query\":\"{user}\"}");
        server.respond(exchange -> {
            exchange.getResponseHeaders().add("Set-Cookie", "state=token-marker");
            json(exchange, 200, "{\"data\":true}");
        });
        assertTrue(http.execute(gitlab, graph).body().get("data").booleanValue());
        assertTrue(http.execute(jira, graph).body().get("data").booleanValue());
        var first = server.request(0);
        assertEquals("/api/graphql", first.uri().getRawPath());
        assertEquals("Bearer gitlab", first.headers().getFirst("Authorization"));
        assertNull(first.headers().getFirst("Private-Token"));
        assertEquals("POST", first.method());
        assertEquals("application/json", first.headers().getFirst("Content-Type"));
        assertEquals("{\"query\":\"{user}\"}", new String(first.body(), UTF_8));
        assertEquals("/gateway/api/graphql?q=a%20b%2B%26%C3%A9", server.request(1).uri().toString());
        assertEquals("Basic jira", server.request(1).headers().getFirst("Authorization"));

        byte[] gzipFixture = gzip(new byte[]{0, -1, 8});
        server.respond(exchange -> {
            exchange.getResponseHeaders().add("Content-Encoding", "gzip");
            reply(exchange, 200, "text/plain; charset=UTF-8", gzipFixture);
        });
        var raw = http.execute(gitlab, new HttpRequestContext(null, null, "GET",
                "projects/a%2Fb/files/x%2Fy/raw", null, null, HttpEncoding.BASE64, null));
        assertArrayEquals(gzipFixture, base64Bytes(raw));
        assertEquals("text/plain; charset=UTF-8", raw.contentType());
        assertEquals(List.of("gzip"), header(raw, "Content-Encoding"));
        assertEquals("/api/v4/projects/a%2Fb/files/x%2Fy/raw", server.request(2).uri().toString());
        var headers = server.request(2).headers();
        assertNull(headers.getFirst("Authorization"));
        assertNull(headers.getFirst("Cookie"));
        assertEquals("token-marker", headers.getFirst("PRIVATE-TOKEN"));

        server.respond(exchange -> json(exchange, 200, "{\"ok\":false}"));
        var patch = new HttpRequestContext(null, null, "PATCH", "/now/table/incident/1", "{}");
        assertEquals(200, http.execute(snow, patch).status());
        assertEquals("PATCH", server.request(3).method());
        assertEquals("/api/now/table/incident/1", server.request(3).uri().getRawPath());
        assertEquals("Basic snow", server.request(3).headers().getFirst("Authorization"));
        assertEquals("application/json", server.request(3).headers().getFirst("Accept"));
        var result = http.execute(slack, new HttpRequestContext(null, null, "POST", "/chat.postMessage", "{}"));
        assertEquals(200, result.status());
        assertNull(result.failure());
        assertFalse(result.body().get("ok").booleanValue());
        assertEquals("Bearer slack", server.request(4).headers().getFirst("Authorization"));
    }

    private List<String> header(HttpResponseContext response, String name) {
        return response.headers().entrySet().stream().filter(e -> name.equalsIgnoreCase(e.getKey()))
                .findFirst().map(Map.Entry::getValue).orElse(List.of());
    }

    @Test void httpErrorsAreValues() {
        var backend = adapter("one");
        server.respond(exchange -> {
            exchange.getResponseHeaders().add("Link", "one");
            exchange.getResponseHeaders().add("Link", "two");
            json(exchange, 400, "{\"bad\":true}");
        });
        var bad = http.execute(backend, get("/"));
        assertEquals(400, bad.status()); assertNull(bad.failure());
        assertTrue(bad.body().get("bad").booleanValue());
        assertEquals(List.of("one", "two"), header(bad, "Link"));
        assertTrue(header(bad, "Content-Type").isEmpty());
        server.respond(exchange -> reply(exchange, 503, "text/plain", "busy".getBytes(UTF_8)));
        assertEquals("busy", http.execute(backend, get("/")).body().stringValue());
        assertEquals(2, server.count());
    }

    @Test void connectionNominatedTypeIsNotRelayed() {
        server.respond(exchange -> {
            exchange.getResponseHeaders().add("Connection", "Keep-Alive, CONTENT-type");
            json(exchange, 200, "true");
        });
        var response = http.execute(adapter("one"), get("/"));
        assertNull(response.contentType());
        assertArrayEquals("true".getBytes(UTF_8), base64Bytes(response));
    }

    @Test void fixedLengthOverflowAndTruncationRetainMetadata() {
        var backend = adapter("one", "max-body-bytes", "32");
        server.respond(exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "text/plain");
            exchange.getResponseHeaders().add("Retry-After", "10");
            exchange.sendResponseHeaders(503, 33);
            exchange.getResponseBody().flush();
        });
        var large = http.execute(backend, get("/large"));
        assertEquals(503, large.status());
        assertEquals("SIZE", large.failure().code());
        assertEquals("text/plain", large.contentType());
        assertEquals(List.of("10"), header(large, "Retry-After"));
        server.respond(exchange -> {
            exchange.sendResponseHeaders(200, 5);
            exchange.getResponseBody().write('x');
            exchange.getResponseBody().flush();
        });
        var truncated = http.execute(backend, get("/truncated"));
        assertEquals(200, truncated.status());
        assertEquals("BACKEND_IO", truncated.failure().code());
        assertNull(truncated.body());
    }

    @Test void absentAndEmptyEntities() {
        var backend = adapter("one", "max-body-bytes", "32");
        for (int status : List.of(200, 204, 304)) {
            server.respond(exchange -> {
                exchange.getResponseHeaders().add("Content-Type", "text/plain");
                if (status == 200) exchange.getResponseHeaders().add("Content-Length", "100");
                exchange.sendResponseHeaders(status, -1);
            });
            var result = http.execute(backend, new HttpRequestContext(null, null,
                    status == 200 ? "HEAD" : "GET", "/", null));
            assertEquals(status, result.status());
            assertNull(result.failure());
            assertNull(result.body());
            assertNull(result.encoding());
        }
        server.respond(exchange -> reply(exchange, 200, "text/plain", new byte[0]));
        assertEquals("", http.execute(backend, get("/")).body().stringValue());
    }

    @Test void noRedirectOrRetry() {
        var redirectedHits = new AtomicInteger();
        var postsAfterDroppedReply = new AtomicInteger();
        server.respond(exchange -> {
            switch (exchange.getRequestURI().getPath()) {
                case "/redirect" -> {
                    exchange.getResponseHeaders().add("Location", server.origin() + "/target");
                    exchange.sendResponseHeaders(302, -1);
                }
                case "/target" -> redirectedHits.incrementAndGet();
                case "/post" -> postsAfterDroppedReply.incrementAndGet();
            }
        });
        var backend = adapter("one");
        var redirect = http.execute(backend, get("/redirect"));
        assertEquals(302, redirect.status()); assertEquals(0, redirectedHits.get());
        var dropped = http.execute(backend, new HttpRequestContext(null, null, "POST", "/post", "write"));
        assertEquals("BACKEND_IO", dropped.failure().code());
        assertEquals(1, postsAfterDroppedReply.get());
        assertEquals("BACKEND_IO", http.execute(backend, get("/drop")).failure().code());
        assertEquals(3, server.count());
    }

    @Test void boundedReads() throws IOException {
        var backend = adapter("one", "max-body-bytes", "32", "response-timeout", "500ms");
        server.respond(exchange -> {
            exchange.sendResponseHeaders(200, 0);
            for (int i = 0; i < 20; i++) {
                exchange.getResponseBody().write('a');
                exchange.getResponseBody().flush();
                Thread.sleep(60);
            }
        });
        var slow = http.execute(backend, get("/slow"));
        assertEquals("TIMEOUT", slow.failure().code());
        assertEquals(200, slow.status());
        var gate = new Gate();
        server.respond(exchange -> {
            exchange.sendResponseHeaders(400, 0);
            exchange.getResponseBody().write(new byte[33]);
            exchange.getResponseBody().flush();
            gate.hold();
        });
        var oversizedChunked = http.execute(backend, get("/large"));
        gate.release();
        assertEquals("SIZE", oversizedChunked.failure().code());
        assertEquals(400, oversizedChunked.status());
        byte[] compressed = gzip(new byte[100]);
        server.respond(exchange -> {
            exchange.getResponseHeaders().add("Content-Encoding", "gzip");
            reply(exchange, 200, "text/plain", compressed);
        });
        assertEquals("SIZE", http.execute(backend, get("/gzip")).failure().code());
    }

    @Test void cancellationAndShutdown() throws Exception {
        var backend = adapter("one", "max-concurrency", "1", "capacity-timeout", "150ms");
        var gate = new Gate();
        server.respond(exchange -> gate.hold());
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = workers.submit(() -> http.execute(backend, get("/blocked")));
            assertTrue(gate.entered());
            assertEquals("TIMEOUT", http.execute(backend, get("/pool")).failure().code());
            assertEquals(1, server.count());
            assertTrue(first.cancel(true));
            server.respond(exchange -> json(exchange, 200, "{}"));
            assertEquals(200, http.execute(backend, get("/next")).status());
            var second = new Gate();
            server.respond(exchange -> second.hold());
            var pending = workers.submit(() -> http.execute(backend, get("/pending")));
            assertTrue(second.entered());
            http.close();
            assertEquals("BACKEND_IO", pending.get(2, TimeUnit.SECONDS).failure().code());
            second.release();
            assertEquals("BACKEND_IO", http.execute(backend, get("/closed")).failure().code());
            assertEquals(3, server.count());
        } finally {
            gate.release();
        }
    }

    @Test void safeFailures(CapturedOutput output) throws IOException {
        var backend = adapter("one", "headers.Authorization", "Bearer token-marker");
        var invalid = http.execute(backend, new HttpRequestContext(Map.of("X-Chth-Cluster-Passphrase",
                "cluster-marker"), null, "POST", "/url-marker", "payload-marker"));
        assertEquals("INVALID_REQUEST", invalid.failure().code());
        assertNull(invalid.status());
        assertEquals("INVALID_REQUEST", http.execute(backend, get("//url-marker")).failure().code());
        assertEquals(0, server.count());
        server.respond(exchange -> {
            exchange.getResponseHeaders().add("Content-Encoding", "gzip");
            exchange.getResponseHeaders().add("Authorization", "token-marker");
            exchange.getResponseHeaders().add("X-Chth-Cluster-Passphrase", "cluster-marker");
            exchange.getResponseHeaders().add("Set-Cookie", "token-marker");
            exchange.getResponseHeaders().add("Retry-After", "5");
            reply(exchange, 502, "text/plain", "payload-marker".getBytes(UTF_8));
        });
        var strict = http.execute(backend, new HttpRequestContext(null, null, null, "/url-marker",
                null, null, HttpEncoding.TEXT, null));
        assertEquals(502, strict.status());
        assertEquals("REPRESENTATION", strict.failure().code());
        assertEquals(List.of("5"), header(strict, "Retry-After"));
        assertArrayEquals("payload-marker".getBytes(UTF_8), base64Bytes(http.execute(backend, get("/"))));
        AdapterDefinition stopped;
        try (var temporary = new BackendFixture()) {
            stopped = adapter("other", "base-url", temporary.origin());
        }
        var refused = http.execute(stopped, get("/url-marker"));
        assertNull(refused.status());
        assertEquals("CONNECT", refused.failure().code());
        var diagnostics = output.getAll() + invalid.failure().message() + strict.headers()
                + strict.failure().message() + refused.failure().message();
        for (String marker : List.of("token-marker", "cluster-marker", "url-marker", "payload-marker",
                "127.0.0.1", "Exception")) assertFalse(diagnostics.contains(marker), marker);
    }
}
