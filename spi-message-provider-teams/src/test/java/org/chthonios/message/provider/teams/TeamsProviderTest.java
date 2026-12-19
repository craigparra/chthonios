package org.chthonios.message.provider.teams;

import com.github.tomakehurst.wiremock.WireMockServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.apache.camel.impl.DefaultCamelContext;
import org.chthonios.core.model.HttpRequestContext;
import org.chthonios.core.conf.jackson.JacksonConf;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.sdk.HttpAddresses;
import org.chthonios.core.sdk.HttpAdapters;
import org.chthonios.http.bus.HttpAdapterRoutes;
import org.chthonios.http.bus.HttpMetrics;
import org.chthonios.http.conf.AdapterCatalog;
import com.github.tomakehurst.wiremock.http.Fault;
import org.chthonios.http.auth.AuthenticationFactory;
import org.chthonios.http.auth.TlsClientCredentials;
import org.chthonios.message.spi.DeliveryOutcome;
import org.chthonios.message.spi.MessageProvider;
import org.chthonios.message.spi.ProviderConfiguration;
import org.chthonios.message.spi.ProviderContext;
import org.chthonios.message.transport.im.InstantMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.junit.jupiter.api.Assertions.*;

class TeamsProviderTest {
    private static final String CHANNEL = "19:abc123@thread.tacv2";
    private static final String OID = "11111111-2222-3333-4444-555555555555";
    private static final String PATH = "/amer/v3/conversations/" + CHANNEL + "/activities";
    private static final ProviderContext CONTEXT = new ProviderContext(Map.of(), "request-1");

    private final WireMockServer connector = new WireMockServer(options().bindAddress("127.0.0.1").dynamicPort());
    private final List<DefaultCamelContext> contexts = new java.util.ArrayList<>();
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private HttpAdapters adapters;
    private MessageProvider<InstantMessage> provider;

    @BeforeEach void start() throws Exception {
        connector.start();
        provider = build(environment(connector.baseUrl()), null);
        adapters = lastAdapters;
        warmUp(adapters, "teams-connector", connector);
    }

    private HttpAdapters lastAdapters;

    /** A provider over its own Camel context and adapters, closed after the test. */
    private MessageProvider<InstantMessage> build(MockEnvironment env, AuthenticationFactory credentials)
            throws Exception {
        var addresses = new HttpAddresses(env);
        var context = new DefaultCamelContext();
        contexts.add(context);
        var catalog = credentials == null ? new AdapterCatalog(env, addresses)
                : new AdapterCatalog(env, addresses, List.of(credentials));
        context.addRoutes(new HttpAdapterRoutes(catalog, new HttpMetrics(registry)));
        context.start();
        lastAdapters = new HttpAdapters(addresses);
        lastAdapters.setObjectMapper(new JacksonConf().objectMapper());
        lastAdapters.setProducer(context.createProducerTemplate());
        return new TeamsFactory(lastAdapters).create(new ProviderConfiguration("teams", settings()));
    }

    private static boolean warm;

    /** A JVM's first HTTP call loads classes for seconds on a slow machine: spend them before a test's timeout runs. */
    private static void warmUp(HttpAdapters adapters, String name, WireMockServer server) {
        for (int i = 0; !warm && i < 5; i++) {
            try {
                warm = adapters.request(name, new HttpRequestContext(Map.of(), null, "GET", "/warm-up", null), "warm-up")
                        .getBody().status() != null;
            } catch (Exception stillCold) {
                // Only the loading matters; try again.
            }
        }
        ThreadLocalState.clear();
        server.resetRequests();
    }

    @AfterEach void stop() throws Exception {
        try {
            ThreadLocalState.clear();
            for (var context : contexts) context.close();
            registry.close();
        } finally {
            connector.stop();
        }
    }

    private static MockEnvironment environment(String baseUrl) {
        return environment(baseUrl, "3s");
    }

    private static MockEnvironment environment(String baseUrl, String responseTimeout) {
        String prefix = "chthonios.adapter.http.adapters.";
        var env = new MockEnvironment()
                .withProperty(prefix + "teams-connector.base-url", baseUrl)
                .withProperty(prefix + "teams-connector.connect-timeout", "3s")
                .withProperty(prefix + "teams-connector.response-timeout", responseTimeout)
                .withProperty(prefix + "teams-graph.base-url", baseUrl);
        env.setActiveProfiles("standalone");
        return env;
    }

    private static Map<String, String> settings() {
        return Map.of("adapter", "teams-connector", "graph-adapter", "teams-graph",
                "service-url", "https://smba.example.org/amer/", "bot-id", "28:" + OID,
                "tenant-id", OID, "app-catalog-id", OID);
    }

    private DeliveryOutcome send(String to) {
        return send(provider, to);
    }

    private static DeliveryOutcome send(MessageProvider<InstantMessage> provider, String to) {
        return provider.prepare(new InstantMessage(List.of(to), "secret text"), CONTEXT).getFirst().execute();
    }

    @Test void channelOutcomes() {
        connector.stubFor(post(PATH).willReturn(aResponse().withStatus(201)
                .withHeader("Content-Type", "application/json").withBody("{\"id\":\"1700000000000\"}")));
        assertEquals(new DeliveryOutcome("accepted", "1700000000000", null), send("channel:" + CHANNEL));
        connector.verify(1, postRequestedFor(urlEqualTo(PATH))
                .withHeader("Content-Type", containing("application/json"))
                .withRequestBody(equalToJson("{\"type\":\"message\",\"text\":\"secret text\"}")));

        var unknown = new DeliveryOutcome("unknown", null, "unconfirmed");
        var failed = new DeliveryOutcome("failed", null, "rejected");
        connector.stubFor(post(PATH).willReturn(aResponse().withStatus(201)
                .withHeader("Content-Type", "application/json").withBody("{}")));
        assertEquals(unknown, send("channel:" + CHANNEL));
        for (int status : List.of(400, 403, 404)) {
            connector.stubFor(post(PATH).willReturn(aResponse().withStatus(status)));
            assertEquals(failed, send("channel:" + CHANNEL), "status " + status);
        }
        for (int status : List.of(500, 502)) {
            connector.stubFor(post(PATH).willReturn(aResponse().withStatus(status)));
            assertEquals(unknown, send("channel:" + CHANNEL), "status " + status);
        }
        // A reply that never comes after the request went out is unknown.
        // 401 and 429 are definite refusals; 408 means the request may have been processed.
        for (int status : List.of(401, 429)) {
            connector.stubFor(post(PATH).willReturn(aResponse().withStatus(status)));
            assertEquals(failed, send("channel:" + CHANNEL), "status " + status);
        }
        connector.stubFor(post(PATH).willReturn(aResponse().withStatus(408)));
        assertEquals(unknown, send("channel:" + CHANNEL));
    }

    @Test void aReplyThatNeverComesAfterSendingIsUnknown() throws Exception {
        connector.stubFor(post(PATH).willReturn(aResponse().withStatus(201)
                .withHeader("Content-Type", "application/json").withBody("{\"id\":\"1\"}").withFixedDelay(6000)));
        var env = environment(connector.baseUrl(), "1s");
        var slow = build(env, null);
        assertEquals(new DeliveryOutcome("unknown", null, "unconfirmed"), send(slow, "channel:" + CHANNEL));
        assertEquals(1, connector.getAllServeEvents().size());
    }

    @Test void aConnectionResetAfterSendingIsUnknown() {
        connector.stubFor(post(PATH).willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));
        assertEquals(new DeliveryOutcome("unknown", null, "unconfirmed"), send("channel:" + CHANNEL));
        assertEquals(1, connector.getAllServeEvents().size());
    }

    /** A throwaway certificate for localhost: the token client checks host names, WireMock's own certificate fails. */
    private static String keystore(java.nio.file.Path dir) throws Exception {
        var file = dir.resolve("tokens.p12");
        var keytool = java.nio.file.Path.of(System.getProperty("java.home"), "bin", "keytool").toString();
        var process = new ProcessBuilder(keytool, "-genkeypair", "-alias", "tokens", "-keyalg", "RSA", "-keysize", "2048",
                "-dname", "CN=localhost", "-ext", "san=dns:localhost,ip:127.0.0.1", "-validity", "2",
                "-storetype", "PKCS12", "-keystore", file.toString(), "-storepass", "password")
                .redirectErrorStream(true).start();
        process.getInputStream().readAllBytes();
        assertEquals(0, process.waitFor());
        return file.toString();
    }

    @Test void aRefusedTokenFailsBeforeAnythingIsSent(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
            throws Exception {
        var tokens = new WireMockServer(options().bindAddress("127.0.0.1").httpDisabled(true).dynamicHttpsPort()
                .keystorePath(keystore(dir)).keystorePassword("password").keyManagerPassword("password")
                .keystoreType("PKCS12"));
        tokens.start();
        try {
            for (int status : List.of(400, 401)) {
                tokens.stubFor(post("/token").willReturn(aResponse().withStatus(status)
                        .withHeader("Content-Type", "application/json").withBody("{\"error\":\"invalid_client\"}")));
                String prefix = "chthonios.adapter.http.adapters.teams-connector.";
                // The origin must be https for client credentials; the connector itself is never reached.
                var env = environment("https://127.0.0.1:" + connector.port(), "5s")
                        .withProperty(prefix + "authentication.type", "oauth2-client-credentials")
                        .withProperty(prefix + "authentication.token-url", "https://localhost:" + tokens.httpsPort() + "/token")
                        .withProperty(prefix + "authentication.client-id", "bot")
                        .withProperty(prefix + "authentication.client-secret", "private-secret")
                        .withProperty(prefix + "authentication.scope", "https://api.botframework.com/.default");
                var authenticated = build(env, TlsClientCredentials.trusting());
                assertEquals(new DeliveryOutcome("failed", null, "rejected"),
                        send(authenticated, "channel:" + CHANNEL), "token status " + status);
            }
            tokens.verify(moreThanOrExactly(1), postRequestedFor(urlEqualTo("/token")));
            assertEquals(0, connector.getAllServeEvents().size(), "the connector is never called");
        } finally {
            tokens.stop();
        }
    }

    @Test void connectFailureBeforeSendingIsFailed() throws Exception {
        var dead = new WireMockServer(options().bindAddress("127.0.0.1").dynamicPort());
        dead.start();
        var env = environment(dead.baseUrl());
        dead.stop();
        assertEquals(new DeliveryOutcome("failed", null, "rejected"), send(build(env, null), "channel:" + CHANNEL));
    }

    @Test void badTargetsFailPrepareWithoutAnyCall() {
        for (String to : List.of("channel:", "channel:a b", "channel:../x", "channel:a/b", "channel:a?b", "user:",
                "user:not-a-guid", "user:" + OID + "x", "chat:" + CHANNEL, CHANNEL, "channel", "CHANNEL:" + CHANNEL,
                "channel:" + "a".repeat(300))) {
            var e = assertThrows(IllegalArgumentException.class,
                    () -> provider.prepare(new InstantMessage(List.of(to), "x"), CONTEXT), to);
            assertEquals("Expected a Teams channel or user target", e.getMessage());
        }
        // A good user target prepares, still without any call.
        assertEquals(1, provider.prepare(new InstantMessage(List.of("user:" + OID), "x"), CONTEXT).size());
        assertEquals(1, provider.prepare(new InstantMessage(List.of("channel:" + CHANNEL), "x"), CONTEXT).size());
        assertEquals(0, connector.getAllServeEvents().size());
    }

    @Test void targetsParse() {
        assertEquals(new TeamsTarget.Channel(CHANNEL), TeamsTarget.parse("channel:" + CHANNEL));
        assertEquals(new TeamsTarget.User(OID), TeamsTarget.parse("user:" + OID));
    }

    @Test void aUserWithoutAChatIsNotPostedTo() {
        // Graph (served here by the same unstubbed WireMock) has no installation, so nothing is posted.
        assertEquals(new DeliveryOutcome("failed", null, "no-chat"), send("user:" + OID));
        connector.verify(0, postRequestedFor(urlPathMatching("/amer/v3/.*")));
    }

    @Test void malformedAdapterNamesFailCreationWithoutEchoingTheName() {
        var factory = new TeamsFactory(adapters);
        for (String key : List.of("adapter", "graph-adapter")) {
            var changed = new HashMap<>(settings());
            changed.put(key, "Private Missing Adapter");
            var e = assertThrows(IllegalArgumentException.class,
                    () -> factory.create(new ProviderConfiguration("teams", changed)), key);
            assertEquals("Invalid Teams adapter name", e.getMessage());
        }
    }

    @Test void settingsAreValidated() {
        var factory = new TeamsFactory(adapters);
        assertEquals("teams", factory.type());
        assertEquals("im", factory.transport());
        var bad = new java.util.ArrayList<Map<String, String>>();
        bad.add(Map.of());
        for (String key : settings().keySet()) {
            var missing = new HashMap<>(settings());
            missing.remove(key);
            bad.add(missing);
        }
        var extra = new HashMap<>(settings());
        extra.put("token", "private");
        bad.add(extra);
        for (var change : List.of(Map.of("service-url", "http://smba.example.org/amer/"),
                Map.of("service-url", "https://user@smba.example.org/"),
                Map.of("service-url", "https://smba.example.org/a?b=c"),
                Map.of("service-url", "https://smba.example.org/../x"),
                Map.of("service-url", "not a url"),
                Map.of("tenant-id", "tenant"), Map.of("bot-id", " "), Map.of("bot-id", "a/b"),
                Map.of("adapter", "http://example.org"), Map.of("graph-adapter", "http://example.org"))) {
            var changed = new HashMap<>(settings());
            changed.putAll(change);
            bad.add(changed);
        }
        for (var settings : bad) {
            var e = assertThrows(IllegalArgumentException.class,
                    () -> factory.create(new ProviderConfiguration("teams", settings)));
            assertFalse(e.getMessage().contains("private"));
        }
        assertNotNull(factory.create(new ProviderConfiguration("teams", settings())));
    }
}
