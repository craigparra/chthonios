package org.chthonios.user.link.slack;

import com.github.tomakehurst.wiremock.WireMockServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.apache.camel.impl.DefaultCamelContext;
import org.chthonios.core.model.HttpRequestContext;
import org.chthonios.core.conf.jackson.JacksonConf;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.sdk.HttpAdapters;
import org.chthonios.core.sdk.HttpAddresses;
import org.chthonios.http.bus.HttpAdapterRoutes;
import org.chthonios.http.bus.HttpMetrics;
import org.chthonios.http.conf.AdapterCatalog;
import org.chthonios.user.spi.SourceConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.json.JsonMapper;
import org.chthonios.user.spi.PrincipalKind;
import org.chthonios.user.spi.SourcePrincipal;
import org.chthonios.user.spi.link.DeliveryAddress;
import org.chthonios.user.spi.link.LinkMethod;
import org.chthonios.user.spi.link.LinkProvider;
import org.chthonios.user.spi.link.LinkProviderFactory;
import org.chthonios.user.spi.link.LinkUnavailableException;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(OutputCaptureExtension.class)
class SlackLinkProviderTest {
    private static final JsonMapper JSON = JsonMapper.shared();
    private static final String EMAIL = "alice+work@example.org";
    private static final String USER = """
            {"ok":true,"user":{"id":"U123ABC","name":"alice","deleted":false,"real_name":"Alice Smith",
             "profile":{"display_name":"ali","email":"alice+work@example.org","phone":"555"}}}""";
    private static final String SUMMARY =
            "{\"name\":\"alice\",\"realName\":\"Alice Smith\",\"displayName\":\"ali\",\"active\":true}";

    private final WireMockServer slack = new WireMockServer(options().bindAddress("127.0.0.1").dynamicPort());
    private final DefaultCamelContext camel = new DefaultCamelContext();
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private HttpAdapters adapters;
    private LinkProvider provider;

    @BeforeEach void start() throws Exception {
        slack.start();
        String prefix = "chthonios.adapter.http.adapters.slack-workspace.";
        var env = new MockEnvironment()
                .withProperty(prefix + "base-url", slack.baseUrl())
                .withProperty(prefix + "base-path", "/api")
                .withProperty(prefix + "headers.Authorization", "Bearer synthetic-backend-token")
                .withProperty(prefix + "connect-timeout", "3s")
                .withProperty(prefix + "response-timeout", "3s");
        env.setActiveProfiles("standalone");
        var addresses = new HttpAddresses(env);
        camel.addRoutes(new HttpAdapterRoutes(new AdapterCatalog(env, addresses), new HttpMetrics(registry)));
        camel.start();
        adapters = new HttpAdapters(addresses);
        adapters.setObjectMapper(new JacksonConf().objectMapper());
        adapters.setProducer(camel.createProducerTemplate());
        warmUp(adapters, "slack-workspace", slack);
        provider = new SlackLinkFactory(adapters).create(new SourceConfiguration("slack", settings()));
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
            camel.close();
            registry.close();
        } finally {
            slack.stop();
        }
    }

    private static Map<String, String> settings() {
        return Map.of("adapter", "slack-workspace", "message-provider", "engineering");
    }

    private static SourcePrincipal principal(String email) {
        return new SourcePrincipal("alice", "a-1", PrincipalKind.PERSON, "Alice", email, null, null, null, null, null,
                null, null, null);
    }

    private void info(String id, String body) {
        slack.stubFor(get(urlPathEqualTo("/api/users.info")).withQueryParam("user", equalTo(id))
                .withHeader("Authorization", equalTo("Bearer synthetic-backend-token")).willReturn(okJson(body)));
    }

    private void lookup(String body) {
        slack.stubFor(get(urlPathEqualTo("/api/users.lookupByEmail")).withQueryParam("email", equalTo(EMAIL))
                .willReturn(okJson(body)));
    }

    @Test void summaryAddressAndUnverifiedMatch(CapturedOutput output) throws Exception {
        assertEquals("slack", provider.name());
        assertEquals(Set.of(LinkMethod.ADMIN), provider.methods());

        info("U123ABC", USER);
        // The email address and phone number that Slack also returns are not shown.
        assertEquals(JSON.readTree(SUMMARY), provider.summary("U123ABC"));
        info("UGONE00", "{\"ok\":false,\"error\":\"user_not_found\"}");
        assertThrows(LinkUnavailableException.class, () -> provider.summary("UGONE00"));
        info("UOTHER0", USER);
        assertThrows(LinkUnavailableException.class, () -> provider.summary("UOTHER0"));

        assertEquals(Optional.of(new DeliveryAddress("im", "engineering", "U123ABC")), provider.address("U123ABC"));

        lookup(USER);
        var candidates = provider.match(principal(EMAIL));
        assertEquals(1, candidates.size());
        assertEquals("U123ABC", candidates.getFirst().externalId());
        assertEquals(JSON.readTree(SUMMARY), candidates.getFirst().summary());
        lookup("{\"ok\":false,\"error\":\"users_not_found\"}");
        assertEquals(List.of(), provider.match(principal(EMAIL)));
        lookup("{\"ok\":false,\"error\":\"missing_scope\"}");
        assertThrows(LinkUnavailableException.class, () -> provider.match(principal(EMAIL)));

        int served = slack.getAllServeEvents().size();
        assertEquals(List.of(), provider.match(principal(null)));
        assertEquals(List.of(), provider.match(principal(" ")));
        // An email address is never an ID or an address, and never vouches for an account.
        assertEquals(Optional.empty(), provider.address(EMAIL));
        assertEquals(Optional.empty(), provider.attribute("staff", "alice"));
        assertThrows(IllegalArgumentException.class, () -> provider.canonical(EMAIL));
        assertEquals(served, slack.getAllServeEvents().size());
        assertFalse(output.getAll().contains(EMAIL));
        assertFalse(output.getAll().contains("U123ABC"));
    }

    @Test void idsHaveOneSpelling() {
        assertEquals("W012A3CDE", provider.canonical("W012A3CDE"));
        for (String invalid : new String[]{null, "", "u123abc", " U123ABC", "U123ABC\n", "C123ABC", "@alice"}) {
            assertThrows(IllegalArgumentException.class, () -> provider.canonical(invalid));
            assertThrows(LinkUnavailableException.class, () -> provider.summary(invalid));
            assertEquals(Optional.empty(), provider.address(invalid));
        }
        assertEquals(0, slack.getAllServeEvents().size());
    }

    @Test void aGroupCanHaveAChannelButNotAPerson() {
        for (String channel : List.of("C01234", "G01234")) {
            assertEquals(Optional.of(new DeliveryAddress("im", "engineering", channel)), provider.channel(channel));
        }
        for (String other : new String[]{null, "#general", "U123ABC", "D01234", "c01234"}) {
            assertEquals(Optional.empty(), provider.channel(other));
        }
        assertEquals(0, slack.getAllServeEvents().size());
    }

    @Test void anOutageIsUnavailable() {
        for (var answer : List.of(serverError(), aResponse().withStatus(429), ok("busy"), okJson("{\"ok\":true}"),
                okJson(USER).withFixedDelay(6000))) {
            slack.stubFor(get(urlPathEqualTo("/api/users.info")).willReturn(answer));
            var failed = assertThrows(LinkUnavailableException.class, () -> provider.summary("U123ABC"));
            assertFalse(failed.getMessage().contains("U123ABC"));
        }
    }

    @Test void creationChecksSettings() {
        for (var settings : List.of(Map.<String, String>of(), Map.of("adapter", "slack-workspace"),
                Map.of("message-provider", "engineering"), Map.of("adapter", " ", "message-provider", "engineering"),
                Map.of("adapter", "../slack", "message-provider", "engineering"),
                Map.of("adapter", "slack-workspace", "message-provider", "Engineering Team"),
                Map.of("adapter", "slack-workspace", "message-provider", "engineering", "token", "x"))) {
            assertThrows(IllegalArgumentException.class,
                    () -> new SlackLinkFactory(adapters).create(new SourceConfiguration("slack", settings)));
        }
    }

    @Test void theModuleSuppliesTheSlackType() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(SlackLinkConfiguration.class))
                .withInitializer(context -> context.getBeanFactory().registerSingleton("httpAdapters", adapters))
                .run(context -> assertEquals("slack", context.getBean(LinkProviderFactory.class).type()));
    }
}
