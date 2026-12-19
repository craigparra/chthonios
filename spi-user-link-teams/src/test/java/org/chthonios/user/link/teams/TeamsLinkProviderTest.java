package org.chthonios.user.link.teams;

import com.github.tomakehurst.wiremock.WireMockServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.apache.camel.impl.DefaultCamelContext;
import org.chthonios.core.model.HttpRequestContext;
import org.chthonios.core.conf.jackson.JacksonConf;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.sdk.HttpAdapters;
import org.chthonios.core.sdk.HttpAddresses;
import org.chthonios.core.sdk.Iam;
import org.chthonios.http.bus.HttpAdapterRoutes;
import org.chthonios.http.bus.HttpMetrics;
import org.chthonios.http.conf.AdapterCatalog;
import org.chthonios.user.spi.PrincipalKind;
import org.chthonios.user.spi.SourceConfiguration;
import org.chthonios.user.spi.SourcePrincipal;
import org.chthonios.user.spi.link.DeliveryAddress;
import org.chthonios.user.spi.link.LinkMethod;
import org.chthonios.user.spi.link.LinkProvider;
import org.chthonios.user.spi.link.LinkProviderFactory;
import org.chthonios.user.spi.link.LinkUnavailableException;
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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(OutputCaptureExtension.class)
class TeamsLinkProviderTest {
    private static final JsonMapper JSON = JsonMapper.shared();
    private static final String AUDIENCE = "https://service-iam-v1.dev.chthonios.org";
    private static final String SECRET = "synthetic-identities-secret";
    private static final String ACCESS = "synthetic-identities-token";
    private static final String TENANT = "72f988bf-86f1-41af-91ab-2d7cd011db47";
    private static final String OTHER_TENANT = "0b9a3c55-1f2e-4d6a-8b7c-9d0e1f2a3b4c";
    private static final String ALICE_OID = "0f8fad5b-d9cb-469f-a165-70867728950e";
    private static final String FOREIGN_OID = "7c9e6679-7425-40de-944b-e07fc1f90ae7";
    private static final String TOKEN = """
            {"access_token":"synthetic-identities-token","token_type":"Bearer","expires_in":300}""";

    private record Call(String realm, String operation, String authorization, Map<String, ?> parameters) {}

    /** Answers each call from a function of the call, recording it. */
    private static final class StubIam extends Iam {
        final List<Call> calls = new ArrayList<>();
        Function<Call, Reply> replies;

        StubIam(Function<Call, Reply> replies) { this.replies = replies; }

        @Override public Reply call(String realm, String operation, String authorization, Map<String, ?> parameters)
                throws Exception {
            var call = new Call(realm, operation, authorization, parameters);
            calls.add(call);
            var reply = replies.apply(call);
            if (reply == null) throw new java.io.IOException("IAM request failed");
            return reply;
        }
    }

    private static Iam.Reply reply(int status, String body) {
        return new Iam.Reply(status, body == null ? null : JSON.readTree(body));
    }

    /** IAM's identities for each subject; any other subject has none. */
    private static Function<Call, Iam.Reply> identities(Map<String, String> bySubject) {
        return call -> call.operation().equals("token") ? reply(200, TOKEN)
                : reply(200, bySubject.getOrDefault((String) call.parameters().get("subject"), "[]"));
    }

    private static String entry(String provider, String tenant, String oid) {
        return "{\"provider\":\"" + provider + "\",\"issuer\":\"https://login.microsoftonline.com/" + tenant
                + "/v2.0\",\"tenant\":\"" + tenant + "\",\"oid\":\"" + oid + "\"}";
    }

    private final WireMockServer graph = new WireMockServer(options().bindAddress("127.0.0.1").dynamicPort());
    private final DefaultCamelContext camel = new DefaultCamelContext();
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private HttpAdapters adapters;
    private StubIam iam;
    private LinkProvider provider;

    @BeforeEach void start() throws Exception {
        graph.start();
        String prefix = "chthonios.adapter.http.adapters.";
        var env = new MockEnvironment()
                .withProperty(prefix + "teams-graph.base-url", graph.baseUrl())
                .withProperty(prefix + "teams-graph.base-path", "/v1.0")
                .withProperty(prefix + "teams-graph.headers.Authorization", "Bearer synthetic-graph-token")
                .withProperty(prefix + "teams-graph.connect-timeout", "3s")
                .withProperty(prefix + "teams-graph.response-timeout", "3s");
        env.setActiveProfiles("standalone");
        var addresses = new HttpAddresses(env);
        camel.addRoutes(new HttpAdapterRoutes(new AdapterCatalog(env, addresses), new HttpMetrics(registry)));
        camel.start();
        adapters = new HttpAdapters(addresses);
        adapters.setObjectMapper(new JacksonConf().objectMapper());
        adapters.setProducer(camel.createProducerTemplate());
        warmUp(adapters, "teams-graph", graph);
        iam = new StubIam(identities(Map.of(
                "alice", "[" + entry("entra", TENANT, ALICE_OID) + "]",
                "gina", "[{\"provider\":\"google\",\"issuer\":\"https://accounts.google.com\",\"tenant\":null,"
                        + "\"oid\":\"" + FOREIGN_OID + "\"}]",
                "henry", "[" + entry("entra", OTHER_TENANT, FOREIGN_OID) + "," + entry("partner-entra", TENANT,
                        FOREIGN_OID) + "]")));
        provider = factory().create(new SourceConfiguration("teams", settings()));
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
            graph.stop();
        }
    }

    private TeamsLinkFactory factory() {
        return new TeamsLinkFactory(iam, AUDIENCE, adapters);
    }

    private static Map<String, String> settings() {
        return Map.of("iam-provider", "entra", "tenant-id", TENANT.toUpperCase(), "graph-adapter", "teams-graph",
                "message-provider", "teams-im", "client-id", "user-identities", "client-secret", SECRET);
    }

    @Test void linkByVouchedOid(CapturedOutput output) throws Exception {
        assertEquals("teams", provider.name());
        assertEquals(Set.of(LinkMethod.ADMIN, LinkMethod.ATTRIBUTE), provider.methods());

        // alice signed in through the configured Entra provider: her oid, from IAM's identities for her subject.
        assertEquals(Optional.of(ALICE_OID), provider.attribute("staff", "alice"));
        assertEquals(2, iam.calls.size());
        var token = iam.calls.get(0);
        assertEquals("staff", token.realm());
        assertEquals("token", token.operation());
        assertEquals(Iam.basic("user-identities", SECRET), token.authorization());
        assertEquals(Map.of("grant_type", "client_credentials", "resource", AUDIENCE, "scope", "iam:identities"),
                token.parameters());
        var lookup = iam.calls.get(1);
        assertEquals("staff", lookup.realm());
        assertEquals("identities", lookup.operation());
        assertEquals(Iam.bearer(ACCESS), lookup.authorization());
        assertEquals(Map.of("subject", "alice"), lookup.parameters());

        // gina signed in only through Google, and henry through Entra in another tenant or another IAM provider.
        assertEquals(Optional.empty(), provider.attribute("staff", "gina"));
        assertEquals(Optional.empty(), provider.attribute("staff", "henry"));
        assertEquals(Optional.empty(), provider.attribute("staff", "nobody"));

        // A tenant in upper case in IAM's reply is still the configured tenant, and the oid is stored lower case.
        iam.replies = identities(Map.of("alice", "[" + entry("entra", TENANT.toUpperCase(),
                ALICE_OID.toUpperCase()) + "]"));
        assertEquals(Optional.of(ALICE_OID), provider.attribute("staff", "alice"));

        // Two different oids through the one provider vouch for no single account.
        iam.replies = identities(Map.of("alice", "[" + entry("entra", TENANT, ALICE_OID) + ","
                + entry("entra", TENANT, FOREIGN_OID) + "]"));
        assertEquals(Optional.empty(), provider.attribute("staff", "alice"));

        // The address is the user's personal chat on the configured api-message instance.
        assertEquals(Optional.of(new DeliveryAddress("im", "teams-im", "user:" + ALICE_OID)),
                provider.address(ALICE_OID));
        assertEquals(Optional.empty(), provider.address("not-a-guid"));
        assertEquals(ALICE_OID, provider.canonical(ALICE_OID.toUpperCase()));
        for (String invalid : new String[]{null, "", " " + ALICE_OID, ALICE_OID + "\n", "{" + ALICE_OID + "}",
                ALICE_OID.replace("-", ""), "alice@example.org"}) {
            var refused = assertThrows(IllegalArgumentException.class, () -> provider.canonical(invalid));
            if (invalid != null && !invalid.isEmpty()) assertFalse(refused.getMessage().contains(invalid.strip()));
        }

        // Email is never read: no guess from a principal's attributes, and no call to IAM or Graph for one.
        int calls = iam.calls.size();
        var alice = new SourcePrincipal("alice", "a-1", PrincipalKind.PERSON, "Alice", "alice@example.org",
                null, null, null, null, null, null, null, null);
        assertEquals(List.of(), provider.match(alice));
        assertEquals(calls, iam.calls.size());
        assertEquals(0, graph.getAllServeEvents().size());

        assertFalse(output.getAll().contains(ALICE_OID));
        assertFalse(output.getAll().contains(FOREIGN_OID));
        assertFalse(output.getAll().contains(ACCESS));
    }

    @Test void anIamOutageIsUnavailable(CapturedOutput output) {
        Map<String, Function<Call, Iam.Reply>> outages = new HashMap<>();
        outages.put("unreachable", call -> null);
        outages.put("token refused", call -> reply(401, "{\"error\":\"invalid_client\"}"));
        outages.put("no bearer", call -> reply(200, "{\"access_token\":\"x\",\"token_type\":\"mac\"}"));
        outages.put("lookup refused", call -> call.operation().equals("token") ? reply(200, TOKEN)
                : reply(403, "{\"error\":\"insufficient_scope\"}"));
        outages.put("lookup failed", call -> call.operation().equals("token") ? reply(200, TOKEN)
                : reply(503, null));
        outages.put("not a list", call -> call.operation().equals("token") ? reply(200, TOKEN)
                : reply(200, "{}"));
        outages.put("bad entry", call -> call.operation().equals("token") ? reply(200, TOKEN)
                : reply(200, "[{\"provider\":\"entra\",\"tenant\":\"" + TENANT + "\"}]"));
        outages.put("bad oid", call -> call.operation().equals("token") ? reply(200, TOKEN)
                : reply(200, "[" + entry("entra", TENANT, "not-a-guid") + "]"));
        outages.forEach((name, answer) -> {
            iam.replies = answer;
            var failed = assertThrows(LinkUnavailableException.class, () -> provider.attribute("staff", "alice"),
                    name);
            assertFalse(failed.getMessage().contains("alice"), name);
        });
        assertFalse(output.getAll().contains(ACCESS));
        assertFalse(output.getAll().contains(ALICE_OID));
    }

    @Test void summaryReadsTwoFieldsFromGraph(CapturedOutput output) throws Exception {
        graph.stubFor(get(urlPathEqualTo("/v1.0/users/" + ALICE_OID))
                .withQueryParam("$select", equalTo("displayName,userPrincipalName"))
                .withHeader("Authorization", equalTo("Bearer synthetic-graph-token"))
                .willReturn(okJson("""
                        {"id":"%s","displayName":"Alice Smith","userPrincipalName":"alice@contoso.example",
                         "mail":"alice@example.org","jobTitle":"Engineer"}""".formatted(ALICE_OID))));
        assertEquals(JSON.readTree("{\"displayName\":\"Alice Smith\",\"userPrincipalName\":\"alice@contoso.example\"}"),
                provider.summary(ALICE_OID));

        graph.stubFor(get(urlPathEqualTo("/v1.0/users/" + FOREIGN_OID)).willReturn(notFound()));
        assertThrows(LinkUnavailableException.class, () -> provider.summary(FOREIGN_OID));
        graph.stubFor(get(urlPathEqualTo("/v1.0/users/" + TENANT)).willReturn(serverError()));
        assertThrows(LinkUnavailableException.class, () -> provider.summary(TENANT));
        int served = graph.getAllServeEvents().size();
        for (String invalid : new String[]{null, "", "../me", ALICE_OID + "?x=1"}) {
            assertThrows(LinkUnavailableException.class, () -> provider.summary(invalid));
        }
        assertEquals(served, graph.getAllServeEvents().size());
        assertFalse(output.getAll().contains(ALICE_OID));
        assertFalse(output.getAll().contains(FOREIGN_OID));
    }

    @Test void creationChecksSettingsWithoutCallingOut() {
        var bad = new HashMap<String, Map<String, String>>();
        for (String key : settings().keySet()) {
            var missing = new HashMap<>(settings());
            missing.remove(key);
            bad.put("missing " + key, missing);
            var blank = new HashMap<>(settings());
            blank.put(key, " ");
            bad.put("blank " + key, blank);
        }
        var extra = new HashMap<>(settings());
        extra.put("email-attribute", "mail");
        bad.put("extra", extra);
        var tenant = new HashMap<>(settings());
        tenant.put("tenant-id", "contoso.onmicrosoft.com");
        bad.put("tenant", tenant);
        var instance = new HashMap<>(settings());
        instance.put("message-provider", "Teams IM");
        bad.put("message-provider", instance);
        var adapter = new HashMap<>(settings());
        adapter.put("graph-adapter", "../graph");
        bad.put("graph-adapter", adapter);
        bad.forEach((name, settings) -> {
            var refused = assertThrows(IllegalArgumentException.class,
                    () -> factory().create(new SourceConfiguration("teams", settings)), name);
            assertFalse(refused.getMessage().contains(SECRET), name);
        });
        assertThrows(IllegalArgumentException.class, () -> new TeamsLinkFactory(iam, " ", adapters)
                .create(new SourceConfiguration("teams", settings())));
        assertEquals(0, iam.calls.size());
        assertEquals(0, graph.getAllServeEvents().size());
        assertEquals("teams", factory().type());
    }

    @Test void theModuleSuppliesTheTeamsTypeWithIamsAudience() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(TeamsLinkConfiguration.class))
                .withInitializer(context -> {
                    context.getBeanFactory().registerSingleton("iamClient", iam);
                    context.getBeanFactory().registerSingleton("httpAdapters", adapters);
                })
                .withPropertyValues("chthonios.service.iam.audience=https://iam.example.org")
                .run(context -> {
                    var factory = context.getBean(LinkProviderFactory.class);
                    assertEquals("teams", factory.type());
                    factory.create(new SourceConfiguration("teams", settings())).attribute("staff", "alice");
                    assertEquals("https://iam.example.org", iam.calls.getFirst().parameters().get("resource"));
                });
    }
}
