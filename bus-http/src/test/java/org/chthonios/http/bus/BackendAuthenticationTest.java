package org.chthonios.http.bus;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.apache.camel.impl.DefaultCamelContext;
import org.apache.camel.spi.CamelEvent;
import org.apache.camel.support.EventNotifierSupport;
import org.chthonios.core.conf.jackson.JacksonConf;
import org.chthonios.core.model.HttpRequestContext;
import org.chthonios.core.sdk.HttpAdapters;
import org.chthonios.core.sdk.HttpAddresses;
import org.chthonios.http.auth.AuthenticationFactory;
import org.chthonios.http.auth.AuthorizationLease;
import org.chthonios.http.auth.BackendAuthentication;
import org.chthonios.http.auth.TokenFixture;
import org.chthonios.http.conf.AdapterCatalog;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import org.springframework.mock.env.MockEnvironment;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.chthonios.http.bus.BackendFixture.json;
import static org.junit.jupiter.api.Assertions.*;

class BackendAuthenticationTest {
    private static final String PREFIX = "chthonios.adapter.http.adapters.sms.";
    private static final String TOKEN = """
            {"token_type":"Bearer","access_token":"grant-canary-%d","expires_in":10}
            """;
    private final AtomicLong ticker = new AtomicLong();
    private final DefaultCamelContext camel = new DefaultCamelContext();
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final StringBuffer exchanges = new StringBuffer();
    private BackendFixture backend;
    private TokenFixture tokens;

    @BeforeEach void setup(@TempDir Path directory) throws Exception {
        tokens = new TokenFixture(directory);
        tokens.respond(e -> TokenFixture.reply(e, 200, TOKEN.formatted(tokens.requests.get())));
        backend = new BackendFixture();
        logs.start();
        root.addAppender(logs);
        camel.getManagementStrategy().addEventNotifier(new EventNotifierSupport() {
            @Override public void notify(CamelEvent event) {
                if (event instanceof CamelEvent.ExchangeEvent item) {
                    var message = item.getExchange().getMessage();
                    exchanges.append(message.getHeaders()).append(message.getBody());
                }
            }
        });
    }

    @AfterEach void stop() throws Exception {
        try (var issuer = tokens; var server = backend) {
            camel.close();
        } finally {
            registry.close();
            root.detachAppender(logs);
            logs.stop();
        }
    }

    // Only this fixture type permits the plain HTTP recording backend. The grant POST uses private TLS.
    private AdapterCatalog catalog(HttpAddresses addresses, MockEnvironment env, BackendAuthentication strategy) {
        var factory = new AuthenticationFactory() {
            @Override public String type() { return "fixture"; }
            @Override public BackendAuthentication create(Map<String, String> settings) { return strategy; }
        };
        return new AdapterCatalog(env, addresses, List.of(factory));
    }

    private MockEnvironment environment(Duration timeout) {
        var env = new MockEnvironment()
                .withProperty(PREFIX + "base-url", backend.origin())
                .withProperty(PREFIX + "authentication.type", "fixture")
                .withProperty(PREFIX + "response-timeout", timeout.toString())
                .withProperty(PREFIX + "max-body-bytes", "128");
        env.setActiveProfiles("standalone");
        return env;
    }

    private HttpAdapters start(Duration timeout) throws Exception {
        var env = environment(timeout);
        var addresses = new HttpAddresses(env);
        var strategy = tokens.factory(ticker::get).create(Map.of("token-url", tokens.url(),
                "client-id", "client-canary", "client-secret", "secret-canary"));
        camel.addRoutes(new HttpAdapterRoutes(catalog(addresses, env, strategy), new HttpMetrics(registry)));
        camel.start();
        var adapters = new HttpAdapters(addresses);
        adapters.setObjectMapper(new JacksonConf().objectMapper());
        adapters.setProducer(camel.createProducerTemplate());
        return adapters;
    }

    private HttpRequestContext post(String path) {
        return new HttpRequestContext(null, null, "POST", path, "{}");
    }

    private void assertPrivate() {
        String exchangeDump = exchanges.toString();
        assertTrue(exchangeDump.contains("/original") || exchangeDump.contains("/denied"));
        assertFalse(exchangeDump.contains("canary"));
        var diagnostics = logs.list.stream().map(event -> event.getFormattedMessage()
                + (event.getThrowableProxy() == null ? "" : ThrowableProxyUtil.asString(event.getThrowableProxy())))
                .toList();
        assertFalse(diagnostics.toString().contains("canary"));
    }

    @Test void evictWithoutReplay() throws Exception {
        var adapters = start(Duration.ofSeconds(5));
        var gate = new BackendFixture.Gate();
        var originalPostCount = new AtomicInteger();
        backend.respond(e -> {
            if (e.getRequestURI().getPath().equals("/original")) {
                originalPostCount.incrementAndGet();
                gate.hold();
                json(e, 401, "{\"error\":\"expired\"}");
            } else json(e, 200, "{}");
        });

        try (var callers = Executors.newVirtualThreadPerTaskExecutor()) {
            var pending = callers.submit(() -> adapters.request("sms", post("/original")).getBody());
            try {
                assertTrue(gate.entered());
                assertEquals("POST", backend.request(0).method());
                assertEquals("Bearer grant-canary-1", backend.request(0).headers().getFirst("Authorization"));
                ticker.set(SECONDS.toNanos(9));
                var renewed = adapters.parallelRequest("sms", List.of(post("/renew"))).getBody().getFirst();
                assertEquals(200, renewed.status());
                assertEquals("Bearer grant-canary-2", backend.request(1).headers().getFirst("Authorization"));
            } finally {
                gate.release();
            }
            var late = pending.get(5, SECONDS);
            assertEquals(401, late.status());
            assertNull(late.failure());
            assertEquals("expired", late.body().get("error").stringValue());
        }
        assertEquals(200, adapters.request("sms", post("/next")).getBody().status());
        assertEquals(1, originalPostCount.get());
        assertEquals(2, tokens.requests.get());
        assertEquals("Bearer grant-canary-2", backend.request(2).headers().getFirst("Authorization"));
        assertPrivate();
    }

    @Test void batchRejectionEvictsBeforeBodyLimit() throws Exception {
        var adapters = start(Duration.ofSeconds(5));
        backend.respond(e -> json(e, 401, "x".repeat(129)));
        var denied = adapters.parallelRequest("sms", List.of(post("/denied"))).getBody().getFirst();
        assertEquals(401, denied.status());
        assertEquals("SIZE", denied.failure().code());
        assertEquals(1, backend.count());
        backend.respond(e -> json(e, 200, "{}"));
        assertEquals(200, adapters.request("sms", post("/next")).getBody().status());
        assertEquals(2, tokens.requests.get());
        assertEquals("Bearer grant-canary-2", backend.request(1).headers().getFirst("Authorization"));
    }

    @Test void validateBeforeGrantAndFailClosed() throws Exception {
        var adapters = start(Duration.ofSeconds(5));
        tokens.respond(e -> TokenFixture.reply(e, 403, "{\"error\":\"error-canary\"}"));
        var invalid = adapters.request("sms", post("/../invalid")).getBody();
        assertEquals("INVALID_REQUEST", invalid.failure().code());
        var forged = new HttpRequestContext(Map.of("Authorization", "forbidden"), null, "POST", "/", null);
        var batch = adapters.parallelRequest("sms", List.of(forged)).getBody();
        assertEquals("INVALID_REQUEST", batch.getFirst().failure().code());
        assertEquals(0, tokens.requests.get());

        var denied = adapters.request("sms", post("/denied")).getBody();
        assertNull(denied.status());
        assertEquals("AUTHENTICATION", denied.failure().code());
        var other = adapters.parallelRequest("sms", List.of(post("/denied"))).getBody().getFirst();
        assertEquals("AUTHENTICATION", other.failure().code());
        assertEquals(2, tokens.requests.get());
        assertEquals(0, backend.count());
        assertPrivate();
    }

    @Test void stalledGrantSharesSingleAndBatchBudget() throws Exception {
        var responseBudget = Duration.ofSeconds(1);
        var testTolerance = Duration.ofMillis(600);
        var adapters = start(responseBudget);
        var received = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        tokens.respond(e -> {
            received.countDown();
            try {
                if (release.await(5, SECONDS)) TokenFixture.reply(e, 200, TOKEN.formatted(1));
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        });
        try (var callers = Executors.newVirtualThreadPerTaskExecutor()) {
            long started = System.nanoTime();
            var single = callers.submit(() -> adapters.request("sms", post("/single")).getBody());
            try {
                assertTrue(received.await(2, SECONDS));
                var batch = adapters.parallelRequest("sms", List.of(post("/a"), post("/b"))).getBody();
                assertEquals("TIMEOUT", single.get(2, SECONDS).failure().code());
                for (var result : batch) assertEquals("TIMEOUT", result.failure().code());
                var elapsed = Duration.ofNanos(System.nanoTime() - started);
                assertTrue(elapsed.compareTo(responseBudget.plus(testTolerance)) <= 0, elapsed.toString());
                assertEquals(1, tokens.requests.get());
            } finally {
                release.countDown();
            }
        }
        assertEquals(0, backend.count());
    }

    @Test void cancellationPreventsDispatchEvenWhenAcquisitionIgnoresInterrupt() throws Exception {
        var worker = new CompletableFuture<Thread>();
        var strategy = new BackendAuthentication() {
            @Override public AuthorizationLease acquire(long deadlineNanos) {
                worker.complete(Thread.currentThread());
                try {
                    Thread.sleep(Duration.ofSeconds(5));
                } catch (InterruptedException ignored) {
                    // A late grant must never authorize dispatch once the caller has left.
                }
                return new AuthorizationLease("Bearer late-canary");
            }
            @Override public void rejected(AuthorizationLease used) {}
        };
        var env = environment(Duration.ofSeconds(5));
        var adapter = catalog(new HttpAddresses(env), env, strategy).require("sms");
        try (var http = new BackendHttp()) {
            var result = new CompletableFuture<String>();
            var caller = Thread.startVirtualThread(() -> {
                var reply = http.execute(adapter, post("/cancelled"));
                result.complete(reply.failure() == null ? "sent" : reply.failure().code());
            });
            var acquisition = worker.get(2, SECONDS);
            caller.interrupt();
            assertEquals("BACKEND_IO", result.get(2, SECONDS));
            assertTrue(acquisition.join(Duration.ofSeconds(2)));
            assertEquals(0, backend.count());
        }
    }
}
