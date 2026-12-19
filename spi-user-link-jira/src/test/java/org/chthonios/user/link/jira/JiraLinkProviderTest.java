package org.chthonios.user.link.jira;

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
class JiraLinkProviderTest {
    private static final JsonMapper JSON = JsonMapper.shared();
    private static final String ACCOUNT = "557058:f5b131bc-0001-4a2b-9c3d-1234567890ab";

    private final WireMockServer jira = new WireMockServer(options().bindAddress("127.0.0.1").dynamicPort());
    private final DefaultCamelContext camel = new DefaultCamelContext();
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private HttpAdapters adapters;
    private LinkProvider provider;

    @BeforeEach void start() throws Exception {
        jira.start();
        String prefix = "chthonios.adapter.http.adapters.jira.";
        var env = new MockEnvironment()
                .withProperty(prefix + "base-url", jira.baseUrl())
                .withProperty(prefix + "base-path", "/rest/api/3")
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
        warmUp(adapters, "jira", jira);
        provider = new JiraLinkFactory(adapters).create(new SourceConfiguration("jira", Map.of("adapter", "jira")));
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
            jira.stop();
        }
    }

    private void answer(com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder answer) {
        jira.stubFor(get(urlPathEqualTo("/rest/api/3/user")).withQueryParam("accountId", equalTo(ACCOUNT))
                .withHeader("Authorization", equalTo("Bearer synthetic-backend-token")).willReturn(answer));
    }

    private static String user(String account, boolean active) {
        return """
                {"accountId":"%s","accountType":"atlassian","active":%s,"displayName":"Mia Krystof",
                 "emailAddress":"mia@example.org"}""".formatted(account, active);
    }

    @Test void summaryOnly(CapturedOutput output) throws Exception {
        assertEquals("jira", provider.name());
        assertEquals(Set.of(LinkMethod.ADMIN), provider.methods());
        for (boolean active : new boolean[]{true, false}) {
            answer(okJson(user(ACCOUNT, active)));
            assertEquals(JSON.readTree("{\"displayName\":\"Mia Krystof\",\"active\":" + active + "}"),
                    provider.summary(ACCOUNT));
        }
        int served = jira.getAllServeEvents().size();
        assertEquals(List.of(), provider.match(new SourcePrincipal("mia", "m-1", PrincipalKind.PERSON, "Mia",
                "mia@example.org", null, null, null, null, null, null, null, null)));
        assertEquals(Optional.empty(), provider.address(ACCOUNT));
        assertEquals(Optional.empty(), provider.channel(ACCOUNT));
        assertEquals(served, jira.getAllServeEvents().size());
        assertFalse(output.getAll().contains(ACCOUNT));
    }

    @Test void anAccountJiraCannotShowIsUnavailable() {
        for (var answer : List.of(notFound(), serverError(), aResponse().withStatus(401), ok("busy"), okJson("{}"),
                okJson(user("unknown", false)), okJson(user(ACCOUNT, true)).withFixedDelay(6000))) {
            answer(answer);
            var failed = assertThrows(LinkUnavailableException.class, () -> provider.summary(ACCOUNT));
            assertFalse(failed.getMessage().contains(ACCOUNT));
        }
        assertEquals("Jira did not answer in time",
                assertThrows(LinkUnavailableException.class, () -> provider.summary(ACCOUNT)).getMessage());
    }

    @Test void idsAreAtlassianAccountIds() {
        for (String valid : List.of(ACCOUNT, "5b10ac8d82e05b22cc7d4ef5", "qm:a1b2:c3d4")) {
            assertEquals(valid, provider.canonical(valid));
        }
        for (String invalid : new String[]{null, "", "unknown", "mia@example.org", " " + ACCOUNT, "a".repeat(129)}) {
            assertThrows(IllegalArgumentException.class, () -> provider.canonical(invalid));
            assertThrows(LinkUnavailableException.class, () -> provider.summary(invalid));
        }
        assertEquals(0, jira.getAllServeEvents().size());
    }

    @Test void creationChecksSettings() {
        for (var settings : List.of(Map.<String, String>of(), Map.of("adapter", " "), Map.of("adapter", "../jira"),
                Map.of("adapter", "jira", "token", "x"))) {
            assertThrows(IllegalArgumentException.class,
                    () -> new JiraLinkFactory(adapters).create(new SourceConfiguration("jira", settings)));
        }
    }

    @Test void theModuleSuppliesTheJiraType() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(JiraLinkConfiguration.class))
                .withInitializer(context -> context.getBeanFactory().registerSingleton("httpAdapters", adapters))
                .run(context -> assertEquals("jira", context.getBean(LinkProviderFactory.class).type()));
    }
}
