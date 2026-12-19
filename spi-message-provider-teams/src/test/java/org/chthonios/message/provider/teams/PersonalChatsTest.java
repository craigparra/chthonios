package org.chthonios.message.provider.teams;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.matching.RequestPatternBuilder;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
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
import org.chthonios.message.spi.DeliveryOutcome;
import org.chthonios.message.spi.MessageProvider;
import org.chthonios.message.spi.ProviderConfiguration;
import org.chthonios.message.spi.ProviderContext;
import org.chthonios.message.transport.im.InstantMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.env.MockEnvironment;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.junit.jupiter.api.Assertions.*;

class PersonalChatsTest {
    private static final String OID = "11111111-2222-3333-4444-555555555555";
    private static final String APP = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee";
    private static final String INSTALLATION = "NjkwM2ZhOTMtNjA1Yi00M2Vm+LTkyMGUt/NzdjNDcyOWY4MjU4=";
    private static final String INSTALLATION_PATH = "NjkwM2ZhOTMtNjA1Yi00M2Vm%2BLTkyMGUt%2FNzdjNDcyOWY4MjU4=";
    private static final String CHAT = "19:" + APP + "_" + OID + "@unq.gbl.spaces";
    private static final String FRESH_CHAT = "19:fresh_" + OID + "@unq.gbl.spaces";
    private static final String APPS = "/v1.0/users/" + OID + "/teamwork/installedApps";
    private static final String CHAT_PATH = APPS + "/" + INSTALLATION_PATH + "/chat";
    private static final DeliveryOutcome NO_CHAT = new DeliveryOutcome("failed", null, "no-chat");
    private static final DeliveryOutcome REJECTED = new DeliveryOutcome("failed", null, "rejected");

    private final WireMockServer connector = new WireMockServer(options().bindAddress("127.0.0.1").dynamicPort());
    private final WireMockServer graphServer = new WireMockServer(options().bindAddress("127.0.0.1").dynamicPort());
    private final Graph graph = new Graph();
    private final DefaultCamelContext context = new DefaultCamelContext();
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private MessageProvider<InstantMessage> provider;
    private HttpAdapters adapters;

    @BeforeEach void start() throws Exception {
        connector.start();
        graphServer.start();
        String prefix = "chthonios.adapter.http.adapters.";
        var env = new MockEnvironment()
                .withProperty(prefix + "teams-connector.base-url", connector.baseUrl())
                .withProperty(prefix + "teams-connector.response-timeout", "3s")
                .withProperty(prefix + "teams-graph.base-url", graphServer.baseUrl())
                .withProperty(prefix + "teams-graph.base-path", "/v1.0")
                .withProperty(prefix + "teams-graph.response-timeout", "3s");
        env.setActiveProfiles("standalone");
        var addresses = new HttpAddresses(env);
        context.addRoutes(new HttpAdapterRoutes(new AdapterCatalog(env, addresses), new HttpMetrics(registry)));
        context.start();
        adapters = new HttpAdapters(addresses);
        adapters.setObjectMapper(new JacksonConf().objectMapper());
        adapters.setProducer(context.createProducerTemplate());
        warmUp(adapters, "teams-graph", graphServer);
        provider = new TeamsFactory(adapters).create(new ProviderConfiguration("teams", Map.of(
                "adapter", "teams-connector", "graph-adapter", "teams-graph",
                "service-url", "https://smba.example.org/amer/", "bot-id", "28:" + APP,
                "tenant-id", OID, "app-catalog-id", APP)));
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
            context.close();
            registry.close();
        } finally {
            connector.stop();
            graphServer.stop();
        }
    }

    /** Graph stubs and counters: listing, installing and reading the personal chat. */
    private final class Graph {
        private static final String NOT_INSTALLED = Scenario.STARTED;
        private static final String INSTALLED = "installed";

        RequestPatternBuilder list() {
            return getRequestedFor(urlPathEqualTo(APPS)).withQueryParam("$expand", equalTo("teamsApp"))
                    .withQueryParam("$filter", equalTo("teamsApp/id eq '" + APP + "'"));
        }

        void notInstalled(int listDelay) {
            graphServer.stubFor(get(urlPathEqualTo(APPS)).inScenario("app").whenScenarioStateIs(NOT_INSTALLED)
                    .withQueryParam("$expand", equalTo("teamsApp"))
                    .withQueryParam("$filter", equalTo("teamsApp/id eq '" + APP + "'"))
                    .willReturn(okJson("{\"value\":[]}").withFixedDelay(listDelay)));
            graphServer.stubFor(get(urlPathEqualTo(APPS)).inScenario("app").whenScenarioStateIs(INSTALLED)
                    .withQueryParam("$expand", equalTo("teamsApp"))
                    .withQueryParam("$filter", equalTo("teamsApp/id eq '" + APP + "'"))
                    .willReturn(okJson("{\"value\":[{\"id\":\"" + INSTALLATION + "\",\"teamsApp\":{\"id\":\""
                            + APP + "\"}}]}")));
            installReturns(201);
            chatReturns(CHAT);
        }

        void installReturns(int status) {
            graphServer.stubFor(post(urlPathEqualTo(APPS)).inScenario("app")
                    .willReturn(aResponse().withStatus(status)).willSetStateTo(INSTALLED));
        }

        void chatReturns(String chat) {
            graphServer.stubFor(get(urlPathEqualTo(CHAT_PATH)).willReturn(okJson("{\"id\":\"" + chat + "\"}")));
        }

        int installs() {
            return graphServer.countRequestsMatching(postRequestedFor(urlPathEqualTo(APPS)).build()).getCount();
        }

        int chatReads() {
            return graphServer.countRequestsMatching(getRequestedFor(urlPathEqualTo(CHAT_PATH)).build()).getCount();
        }

        private int warm = -1;
        private int warmChats;

        void warmed() {
            warm = graphServer.getAllServeEvents().size();
            warmChats = chatReads();
        }

        int callsAfterWarm() {
            return graphServer.getAllServeEvents().size() - warm;
        }

        int chatRefetches() {
            return chatReads() - warmChats;
        }
    }

    private static String activities(String chat) {
        return "/amer/v3/conversations/" + chat + "/activities";
    }

    private void connectorReturns(String chat, int status) {
        var reply = aResponse().withStatus(status);
        if (status == 201) reply.withHeader("Content-Type", "application/json").withBody("{\"id\":\"1700\"}");
        connector.stubFor(post(activities(chat)).willReturn(reply));
    }

    private DeliveryOutcome send() {
        return provider.prepare(new InstantMessage(List.of("user:" + OID), "secret text"),
                new ProviderContext(Map.of(), "request-1")).getFirst().execute();
    }

    private static DeliveryOutcome outcome(CompletableFuture<DeliveryOutcome> delivery) throws Exception {
        return delivery.get(10, TimeUnit.SECONDS);
    }

    @Test void installOnceAndCache() throws Exception {
        graph.notInstalled(0);
        connectorReturns(CHAT, 201);

        assertEquals(new DeliveryOutcome("accepted", "1700", null), send());
        assertEquals(1, graph.installs());
        graphServer.verify(2, graph.list());
        graphServer.verify(1, postRequestedFor(urlPathEqualTo(APPS))
                .withHeader("Content-Type", containing("application/json"))
                .withRequestBody(equalToJson("{\"teamsApp@odata.bind\":"
                        + "\"https://graph.microsoft.com/v1.0/appCatalogs/teamsApps/" + APP + "\"}")));
        connector.verify(1, postRequestedFor(urlEqualTo(activities(CHAT)))
                .withRequestBody(equalToJson("{\"type\":\"message\",\"text\":\"secret text\"}")));

        graph.warmed();
        assertEquals("accepted", send().status());
        assertEquals(0, graph.callsAfterWarm());
        connector.verify(2, postRequestedFor(urlEqualTo(activities(CHAT))));
    }

    @Test void twoConcurrentFirstDeliveriesBothDeliverWithOneInstall() throws Exception {
        graph.notInstalled(300);
        connectorReturns(CHAT, 201);
        var ready = new CountDownLatch(2);
        var go = new CountDownLatch(1);
        var concurrentA = CompletableFuture.supplyAsync(() -> await(ready, go));
        var concurrentB = CompletableFuture.supplyAsync(() -> await(ready, go));
        assertTrue(ready.await(5, TimeUnit.SECONDS));
        go.countDown();

        assertEquals("accepted", outcome(concurrentA).status());
        assertEquals("accepted", outcome(concurrentB).status());
        assertEquals(1, graph.installs());
        connector.verify(2, postRequestedFor(urlEqualTo(activities(CHAT))));
    }

    private DeliveryOutcome await(CountDownLatch ready, CountDownLatch go) {
        try {
            ready.countDown();
            go.await();
            return send();
        } catch (InterruptedException interrupted) {
            throw new IllegalStateException(interrupted);
        }
    }

    @Test void anAlreadyInstalledConflictContinuesToTheChat() {
        graph.notInstalled(0);
        graph.installReturns(409);
        connectorReturns(CHAT, 201);

        assertEquals("accepted", send().status());
        assertEquals(1, graph.installs());
        assertEquals(1, graph.chatReads());
    }

    @Test void anInstalledAppIsNotInstalledAgain() {
        graph.notInstalled(0);
        graph.installReturns(201);
        // A first list already shows the installation.
        graphServer.setScenarioState("app", "installed");
        connectorReturns(CHAT, 201);

        assertEquals("accepted", send().status());
        assertEquals(0, graph.installs());
        graphServer.verify(1, graph.list());
    }

    @Test void aStaleConversationIsRefetchedOnce() {
        graph.notInstalled(0);
        connectorReturns(CHAT, 201);
        assertEquals("accepted", send().status());
        graph.warmed();

        connectorReturns(CHAT, 404);
        graph.chatReturns(FRESH_CHAT);
        connectorReturns(FRESH_CHAT, 201);
        assertEquals("accepted", send().status());
        assertEquals(1, graph.chatRefetches());
        connector.verify(1, postRequestedFor(urlEqualTo(activities(FRESH_CHAT))));

        // The fresh conversation is cached.
        graph.warmed();
        assertEquals("accepted", send().status());
        assertEquals(0, graph.callsAfterWarm());
    }

    @Test void aSecond404Fails() {
        graph.notInstalled(0);
        connectorReturns(CHAT, 201);
        assertEquals("accepted", send().status());
        graph.warmed();

        connectorReturns(CHAT, 404);
        assertEquals(REJECTED, send());
        assertEquals(1, graph.chatRefetches());
        connector.verify(3, postRequestedFor(urlEqualTo(activities(CHAT))));

        // The dead conversation isn't kept: the next delivery asks Graph again.
        connectorReturns(CHAT, 201);
        assertEquals("accepted", send().status());
        assertEquals(2, graph.chatRefetches());
    }

    private ListAppender<ILoggingEvent> captureLog() {
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        ((Logger) LoggerFactory.getLogger(PersonalChats.class)).addAppender(appender);
        return appender;
    }

    private static void releaseLog(ListAppender<ILoggingEvent> appender) {
        ((Logger) LoggerFactory.getLogger(PersonalChats.class)).detachAppender(appender);
    }

    private static void assertNoIdentifiers(List<ILoggingEvent> events) {
        for (var event : events) {
            var line = event.getFormattedMessage() + " " + event.getThrowableProxy();
            for (var secret : List.of(OID, APP, INSTALLATION, "request-1", "secret text", "Bearer", "token")) {
                assertFalse(line.contains(secret), line);
            }
        }
    }

    @Test void aWaiterGivesUpAfterTwentySeconds() {
        // Under api-message's 30 s unit timeout, which also has to cover the post and a stale-chat retry.
        assertEquals(Duration.ofSeconds(20), TeamsFactory.LOOKUP_WAIT);
    }

    @Test void aFailedListingLogsOneWarnWithTheStepAndStatusOnly() {
        var log = captureLog();
        try {
            graphServer.stubFor(get(urlPathEqualTo(APPS)).willReturn(aResponse().withStatus(403)
                    .withBody("{\"error\":\"" + OID + " " + INSTALLATION + "\"}")));
            assertEquals(NO_CHAT, send());
            assertEquals(1, log.list.size());
            assertEquals(Level.WARN, log.list.getFirst().getLevel());
            assertEquals("Teams chat lookup failed at step list (HTTP status 403)",
                    log.list.getFirst().getFormattedMessage());
            assertNoIdentifiers(log.list);
        } finally {
            releaseLog(log);
        }
    }

    @Test void aFailedInstallAndAFailedChatReadLogTheirSteps() {
        var log = captureLog();
        try {
            graph.notInstalled(0);
            graph.installReturns(403);
            assertEquals(NO_CHAT, send());
            assertEquals("Teams chat lookup failed at step install (HTTP status 403)",
                    log.list.getFirst().getFormattedMessage());

            log.list.clear();
            graphServer.resetAll();
            graph.notInstalled(0);
            graphServer.setScenarioState("app", "installed");
            graphServer.stubFor(get(urlPathEqualTo(CHAT_PATH)).willReturn(aResponse().withStatus(404)));
            assertEquals(NO_CHAT, send());
            assertEquals(1, log.list.size());
            assertEquals("Teams chat lookup failed at step chat (HTTP status 404)",
                    log.list.getFirst().getFormattedMessage());
            assertNoIdentifiers(log.list);
        } finally {
            releaseLog(log);
        }
    }

    @Test void aLostReplyLogsAFixedWordInsteadOfAStatus() {
        var log = captureLog();
        try {
            graphServer.stubFor(get(urlPathEqualTo(APPS)).willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));
            assertEquals(NO_CHAT, send());
            assertEquals(1, log.list.size());
            assertEquals("Teams chat lookup failed at step list (no HTTP status)",
                    log.list.getFirst().getFormattedMessage());
            assertNoIdentifiers(log.list);
        } finally {
            releaseLog(log);
        }
    }

    @Test void waitersOnASharedFailedLookupDoNotLogAgain() throws Exception {
        var log = captureLog();
        try {
            graphServer.stubFor(get(urlPathEqualTo(APPS)).willReturn(aResponse().withStatus(500).withFixedDelay(400)));
            var ready = new CountDownLatch(3);
            var go = new CountDownLatch(1);
            var all = List.of(CompletableFuture.supplyAsync(() -> await(ready, go)),
                    CompletableFuture.supplyAsync(() -> await(ready, go)),
                    CompletableFuture.supplyAsync(() -> await(ready, go)));
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            go.countDown();
            for (var one : all) assertEquals(NO_CHAT, outcome(one));
            assertEquals(1, graphServer.countRequestsMatching(graph.list().build()).getCount());
            assertEquals(1, log.list.size());
        } finally {
            releaseLog(log);
        }
    }

    @Test void aWaiterOnAStuckLookupGivesUpWithinItsBound() throws Exception {
        graph.notInstalled(1000);
        var chats = new PersonalChats(adapters.get("teams-graph"), APP,
                new ChatCache(10, Duration.ofHours(1), System::nanoTime), Duration.ofMillis(200));
        var leader = CompletableFuture.supplyAsync(() -> chats.conversation(OID, "leader"));
        // The leader has claimed the lookup once its first listing reaches Graph, which then takes 1 s to answer.
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (graphServer.countRequestsMatching(graph.list().build()).getCount() == 0) {
            assertTrue(System.nanoTime() < deadline, "the leader's listing never reached Graph");
            Thread.sleep(5);
        }
        long started = System.nanoTime();
        assertNull(chats.conversation(OID, "waiter"));
        long waited = Duration.ofNanos(System.nanoTime() - started).toMillis();
        assertTrue(waited >= 150, "waited " + waited + " ms");
        // The waiter gave up on its own bound, not because the leader finished.
        assertFalse(leader.isDone());
        assertEquals(CHAT, leader.get(10, TimeUnit.SECONDS));
    }

    @Test void otherConnectorRefusalsDoNotRefetch() {
        graph.notInstalled(0);
        connectorReturns(CHAT, 201);
        assertEquals("accepted", send().status());
        graph.warmed();

        connectorReturns(CHAT, 403);
        assertEquals(REJECTED, send());
        connectorReturns(CHAT, 500);
        assertEquals(new DeliveryOutcome("unknown", null, "unconfirmed"), send());
        assertEquals(0, graph.callsAfterWarm());
    }

    @Test void aGraphRefusalFailsWithoutCallingTheConnector() {
        connectorReturns(CHAT, 201);
        graphServer.stubFor(get(urlPathEqualTo(APPS)).willReturn(aResponse().withStatus(403)));
        assertEquals(NO_CHAT, send());
        assertEquals(0, connector.getAllServeEvents().size());
        // A refused listing says nothing about whether the app is installed, so nothing is installed.
        assertEquals(0, graph.installs());

        // Failures are not cached: the next delivery asks Graph again.
        int before = graphServer.getAllServeEvents().size();
        assertEquals(NO_CHAT, send());
        assertEquals(before + 1, graphServer.getAllServeEvents().size());
        assertEquals(0, connector.getAllServeEvents().size());
    }

    @Test void everyGraphFailureFailsWithoutCallingTheConnector() {
        connectorReturns(CHAT, 201);
        for (int status : List.of(400, 401, 404, 429, 500, 503)) {
            graphServer.resetAll();
            graph.notInstalled(0);
            graph.installReturns(status);
            assertEquals(NO_CHAT, send(), "install " + status);

            graphServer.resetAll();
            graph.notInstalled(0);
            graphServer.setScenarioState("app", "installed");
            graphServer.stubFor(get(urlPathEqualTo(CHAT_PATH)).willReturn(aResponse().withStatus(status)));
            assertEquals(NO_CHAT, send(), "chat " + status);
        }
        for (String body : List.of("{}", "{\"id\":\"\"}", "{\"id\":\"a/b\"}", "{\"id\":7}", "not json")) {
            graphServer.resetAll();
            graph.notInstalled(0);
            graphServer.setScenarioState("app", "installed");
            graphServer.stubFor(get(urlPathEqualTo(CHAT_PATH)).willReturn(aResponse().withStatus(200)
                    .withHeader("Content-Type", "application/json").withBody(body)));
            assertEquals(NO_CHAT, send(), "chat body " + body);
        }
        // An install that succeeds but never shows up in the listing.
        graphServer.resetAll();
        graph.notInstalled(0);
        graphServer.stubFor(post(urlPathEqualTo(APPS)).willReturn(aResponse().withStatus(201)));
        assertEquals(NO_CHAT, send());
        // A listing whose installation ID could not be a Graph ID.
        graphServer.resetAll();
        graphServer.stubFor(get(urlPathEqualTo(APPS)).willReturn(okJson("{\"value\":[{\"id\":\"a?b\"}]}")));
        assertEquals(NO_CHAT, send());
        // A lost Graph reply.
        graphServer.resetAll();
        graphServer.stubFor(get(urlPathEqualTo(APPS)).willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));
        assertEquals(NO_CHAT, send());
        graphServer.resetAll();
        graphServer.stubFor(get(urlPathEqualTo(APPS)).willReturn(okJson("{\"value\":[]}").withFixedDelay(6000)));
        assertEquals(NO_CHAT, send());
        assertEquals(0, connector.getAllServeEvents().size());
    }

    @Test void prepareMakesNoCalls() {
        provider.prepare(new InstantMessage(List.of("user:" + OID), "x"), new ProviderContext(Map.of(), "r"));
        assertEquals(0, graphServer.getAllServeEvents().size());
        assertEquals(0, connector.getAllServeEvents().size());
    }

    @Test void theCacheIsBoundedAndExpires() {
        var now = new AtomicLong();
        var cache = new ChatCache(2, Duration.ofHours(24), now::get);
        cache.put("a", "1");
        cache.put("b", "2");
        assertEquals("1", cache.get("a"));
        cache.put("c", "3");
        // The least recently used entry goes first.
        assertNull(cache.get("b"));
        assertEquals("1", cache.get("a"));
        assertEquals("3", cache.get("c"));

        now.addAndGet(Duration.ofHours(24).toNanos());
        assertNull(cache.get("a"));
        assertNull(cache.get("c"));

        cache.put("d", "4");
        cache.evict("d", "other");
        assertEquals("4", cache.get("d"));
        cache.evict("d", "4");
        assertNull(cache.get("d"));
    }
}
