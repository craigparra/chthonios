package org.chthonios.http.auth;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.URLDecoder;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.chthonios.http.auth.TokenFixture.reply;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ClientCredentialsTest {
    private static final String LONG = """
            {"token_type":"Bearer","access_token":"first","expires_in":3600}""";
    private static final String SHORT = """
            {"token_type":"bearer","access_token":"second","expires_in":"10"}""";
    private static TokenFixture tokens;
    private final AtomicLong now = new AtomicLong();
    private ClientCredentialsFactory factory;

    @BeforeAll static void start(@TempDir Path directory) throws Exception { tokens = new TokenFixture(directory); }
    @AfterAll static void stop() { if (tokens != null) tokens.close(); }

    @BeforeEach void setup() {
        factory = tokens.factory(now::get);
        tokens.requests.set(0);
    }

    private Map<String, String> settings() {
        return new HashMap<>(Map.of("token-url", tokens.url(), "client-id", "id:+ &é", "client-secret", "a+b&c"));
    }

    private static long deadline() { return System.nanoTime() + SECONDS.toNanos(10); }

    @Test void shareAcquisitionAndRespectExpiry() throws Exception {
        var auth = factory.create(settings());
        var grants = wave(auth, 200);
        assertEquals(1, tokens.requests.get());
        var first = grants.getFirst().get(5, SECONDS);
        assertEquals("Bearer first", first.authorization());
        for (var grant : grants) assertSame(first, grant.get(5, SECONDS));

        tokens.respond(exchange -> reply(exchange, 200, SHORT));
        now.set(SECONDS.toNanos(3540) - 1);
        assertSame(first, auth.acquire(deadline()));
        now.incrementAndGet();
        var second = auth.acquire(deadline());
        assertEquals("Bearer second", second.authorization());
        now.addAndGet(SECONDS.toNanos(9) - 1);
        assertSame(second, auth.acquire(deadline()));
        now.incrementAndGet();
        var replacement = auth.acquire(deadline());
        assertNotSame(second, replacement);
        auth.rejected(second);
        assertSame(replacement, auth.acquire(deadline()));
        auth.rejected(replacement);
        assertNotSame(replacement, auth.acquire(deadline()));
        assertEquals(4, tokens.requests.get());
    }

    @Test void shareFailureThenAllowNextCallToRecover() throws Exception {
        var auth = factory.create(settings());
        for (var grant : wave(auth, 503)) {
            var error = assertThrows(ExecutionException.class, () -> grant.get(5, SECONDS));
            assertInstanceOf(IOException.class, error.getCause());
        }
        assertEquals(1, tokens.requests.get());
        tokens.respond(exchange -> reply(exchange, 200, LONG));
        assertEquals("Bearer first", auth.acquire(deadline()).authorization());
        assertEquals(2, tokens.requests.get());
    }

    @Test void shareOwnerDeadlineWithLaterWaiterWhenOuterTimeoutInterruptsFirst() throws Exception {
        interruptOwner(true, SocketTimeoutException.class, SocketTimeoutException.class);
    }

    @Test void preserveOwnerCancellationBeforeDeadline() throws Exception {
        interruptOwner(false, InterruptedException.class, IOException.class);
    }

    private void interruptOwner(boolean expire, Class<?> ownerFailure, Class<?> waiterFailure) throws Exception {
        // Hold the token exchange past its own timer so only the outer call can cancel it.
        var endpoint = mock(TokenEndpoint.class);
        var entered = new CountDownLatch(1);
        when(endpoint.fetch(anyLong())).thenAnswer(call -> {
            entered.countDown();
            new CountDownLatch(1).await(5, SECONDS);
            throw new AssertionError("Expected cancellation");
        });
        var auth = new ClientCredentials(endpoint, now::get);
        long expires = expire ? System.nanoTime() + MILLISECONDS.toNanos(300) : deadline();
        var grant = new FutureTask<>(() -> auth.acquire(expires));
        var owner = Thread.startVirtualThread(grant);
        var follower = new FutureTask<>(() -> auth.acquire(deadline()));
        try {
            assertTrue(entered.await(2, SECONDS));
            awaitWaiters(List.of(Thread.startVirtualThread(follower)));
            if (expire) {
                while (expires - System.nanoTime() > 0) Thread.sleep(1);
            }
        } finally {
            owner.interrupt();
        }
        var shared = assertThrows(ExecutionException.class, () -> follower.get(2, SECONDS));
        var direct = assertThrows(ExecutionException.class, () -> grant.get(2, SECONDS));
        assertEquals(waiterFailure, shared.getCause().getClass());
        assertEquals(ownerFailure, direct.getCause().getClass());
    }

    private List<FutureTask<AuthorizationLease>> wave(BackendAuthentication auth, int status) throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        tokens.respond(exchange -> {
            entered.countDown();
            await(release);
            reply(exchange, status, LONG);
        });
        var grants = new ArrayList<FutureTask<AuthorizationLease>>();
        var waiters = new ArrayList<Thread>();
        try {
            for (int i = 0; i < 8; i++) {
                var grant = new FutureTask<>(() -> auth.acquire(deadline()));
                grants.add(grant);
                var thread = Thread.startVirtualThread(grant);
                if (i == 0) assertTrue(entered.await(5, SECONDS));
                else waiters.add(thread);
            }
            // Don't release a failed response until all seven followers are waiting on this acquisition.
            awaitWaiters(waiters);
            assertThrows(SocketTimeoutException.class, () -> auth.acquire(System.nanoTime() + MILLISECONDS.toNanos(30)));
        } finally {
            release.countDown();
        }
        return grants;
    }

    private static void awaitWaiters(List<Thread> waiters) throws InterruptedException {
        long end = System.nanoTime() + SECONDS.toNanos(5);
        while (waiters.stream().anyMatch(t -> t.getState() != Thread.State.TIMED_WAITING)) {
            assertTrue(end - System.nanoTime() > 0);
            Thread.sleep(1);
        }
    }

    private static void await(CountDownLatch latch) throws IOException {
        try {
            if (!latch.await(10, SECONDS)) throw new IOException();
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            throw new IOException();
        }
    }

    @Test void isolateAdaptersAndEncodeBothMethods() throws Exception {
        var body = new AtomicReference<String>();
        var basic = new AtomicReference<String>();
        var method = new AtomicReference<String>();
        var contentType = new AtomicReference<String>();
        tokens.respond(exchange -> {
            method.set(exchange.getRequestMethod());
            contentType.set(exchange.getRequestHeaders().getFirst("Content-Type"));
            basic.set(exchange.getRequestHeaders().getFirst("Authorization"));
            body.set(new String(exchange.getRequestBody().readAllBytes(), UTF_8));
            reply(exchange, 200, tokens.requests.get() == 1 ? LONG : SHORT);
        });
        var settings = settings();
        settings.put("scope", "one +&");
        settings.put("client-authentication", "client-secret-post");
        var post = factory.create(settings);
        settings.put("scope", "two");
        settings.put("client-authentication", "client-secret-basic");
        var header = factory.create(settings);
        assertEquals("Bearer first", post.acquire(deadline()).authorization());
        assertEquals("POST", method.get());
        assertTrue(contentType.get().startsWith("application/x-www-form-urlencoded"));
        assertNull(basic.get());
        var form = new HashMap<String, String>();
        for (String pair : body.get().split("&")) {
            var parts = pair.split("=", 2);
            form.put(parts[0], URLDecoder.decode(parts[1], UTF_8));
        }
        assertEquals("a+b&c", form.get("client_secret"));
        assertEquals(Map.of("client_id", "id:+ &é", "client_secret", "a+b&c", "grant_type", "client_credentials",
                "scope", "one +&"), form);

        assertEquals("Bearer second", header.acquire(deadline()).authorization());
        assertEquals("grant_type=client_credentials&scope=two", body.get());
        assertTrue(basic.get().startsWith("Basic "));
        assertEquals("id%3A%2B+%26%C3%A9:a%2Bb%26c", new String(Base64.getDecoder().decode(basic.get().substring(6)), UTF_8));
        assertEquals("Bearer first", post.acquire(deadline()).authorization());
        assertEquals(2, tokens.requests.get());
    }

    @Test void refuseInvalidConfigurationBeforePosting() {
        assertEquals("oauth2-client-credentials", new ClientCredentialsFactory().type());
        for (String url : List.of("http://host/token", "https:///token", "/token", "https:token",
                "https://user:password@host/token", "https://host/token#fragment", "https://host:/token",
                "https://host:0", "https://host:65536/token", "https://host/invalid path")) {
            var bad = settings();
            bad.put("token-url", url);
            var failure = assertThrows(IllegalArgumentException.class, () -> factory.create(bad));
            assertNull(failure.getCause());
            assertFalse(failure.getMessage().contains(url));
        }
        for (String field : List.of("client-id", "client-secret", "token-url", "client-authentication", "extra")) {
            var bad = settings();
            bad.put(field, " ");
            assertThrows(IllegalArgumentException.class, () -> factory.create(bad));
        }
        assertEquals(0, tokens.requests.get());
    }

    @Test void rejectRedirectAndDoNotCarryCookies() throws Exception {
        var redirectedRequests = new AtomicInteger();
        var cookie = new AtomicReference<String>();
        tokens.respond(exchange -> {
            if (exchange.getRequestURI().getPath().equals("/token/other")) {
                redirectedRequests.incrementAndGet();
                reply(exchange, 200, LONG);
            } else {
                exchange.getResponseHeaders().set("Location", tokens.url() + "/other");
                exchange.getResponseHeaders().set("Set-Cookie", "session=one");
                reply(exchange, 307, LONG);
            }
        });
        var auth = factory.create(settings());
        assertThrows(IOException.class, () -> auth.acquire(deadline()));
        assertEquals(0, redirectedRequests.get());
        tokens.respond(exchange -> {
            cookie.set(exchange.getRequestHeaders().getFirst("Cookie"));
            reply(exchange, 200, LONG);
        });
        auth.acquire(deadline());
        assertNull(cookie.get());
        assertEquals(2, tokens.requests.get());
    }

    @Test void rejectsOversizedChunkedTokenWithoutCachingIt() throws Exception {
        var auth = factory.create(settings());
        tokens.respond(exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().write((LONG + " ".repeat(65536)).getBytes(UTF_8));
        });
        assertThrows(IOException.class, () -> auth.acquire(deadline()));
        tokens.respond(exchange -> reply(exchange, 200, SHORT));
        assertEquals("Bearer second", auth.acquire(deadline()).authorization());
        assertEquals(2, tokens.requests.get());
    }

    @Test void neverCacheInvalidResponses() throws Exception {
        var auth = factory.create(settings());
        var invalid = List.of("{}", "{", LONG + " {}", LONG.replace("Bearer", "Basic"), LONG.replace("first", " "),
                LONG.replace("first", "one\\r\\ntwo"), LONG.replace("\"first\"", "42"), LONG.replace("3600", "1.5"),
                LONG.replace("3600", "0"), LONG.replace("3600", "-1"), LONG.replace("3600", "9223372037"),
                LONG.replace("3600", "9223372036854775808"), SHORT.replace("10", "1.0"),
                SHORT.replace("10", "+1"), SHORT.replace("10", "99999999999999999999"),
                LONG.replace("3600", "1,\"expires_in\":2"), LONG + " ".repeat(65536));
        for (String body : invalid) {
            tokens.respond(exchange -> reply(exchange, 200, body));
            var error = assertThrows(IOException.class, () -> auth.acquire(deadline()));
            assertNull(error.getCause());
            assertFalse(error.getMessage().contains("first"));
        }
        assertEquals(invalid.size(), tokens.requests.get());
        tokens.respond(exchange -> reply(exchange, 200, LONG));
        assertEquals("Bearer first", auth.acquire(deadline()).authorization());
    }

    @Test void chargeTimeSpentFetchingBeforePublishing() throws Exception {
        var auth = factory.create(settings());
        tokens.respond(exchange -> {
            now.addAndGet(SECONDS.toNanos(10));
            reply(exchange, 200, SHORT);
        });
        assertThrows(IOException.class, () -> auth.acquire(deadline()));
        tokens.respond(exchange -> {
            now.addAndGet(SECONDS.toNanos(8));
            reply(exchange, 200, SHORT);
        });
        var lease = auth.acquire(deadline());
        now.addAndGet(SECONDS.toNanos(1));
        assertNotSame(lease, auth.acquire(deadline()));
        assertEquals(3, tokens.requests.get());
    }

    @Test void boundSlowStreamsAndRejectExpiredDeadlines() throws Exception {
        var auth = factory.create(settings());
        assertThrows(SocketTimeoutException.class, () -> auth.acquire(System.nanoTime()));
        assertEquals(0, tokens.requests.get());
        var entered = new CountDownLatch(1);
        tokens.respond(exchange -> {
            exchange.sendResponseHeaders(200, 0);
            entered.countDown();
            for (int i = 0; i < 60; i++) {
                exchange.getResponseBody().write(' ');
                exchange.getResponseBody().flush();
                try {
                    Thread.sleep(100);
                } catch (InterruptedException cancelled) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        });
        long start = System.nanoTime();
        assertThrows(SocketTimeoutException.class, () -> auth.acquire(start + SECONDS.toNanos(1)));
        assertEquals(0, entered.getCount());
        assertTrue(System.nanoTime() - start < SECONDS.toNanos(3));
        tokens.respond(exchange -> reply(exchange, 200, LONG));
        assertEquals("Bearer first", auth.acquire(deadline()).authorization());
    }
}
