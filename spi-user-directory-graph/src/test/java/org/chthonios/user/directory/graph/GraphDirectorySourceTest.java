package org.chthonios.user.directory.graph;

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
import org.chthonios.core.sdk.Iam;
import org.chthonios.user.spi.DirectoryScan;
import org.chthonios.user.spi.DirectorySource;
import org.chthonios.user.spi.DirectorySourceFactory;
import org.chthonios.user.spi.PrincipalKind;
import org.chthonios.user.spi.SourceGroup;
import org.chthonios.user.spi.SourcePrincipal;
import org.chthonios.user.spi.SourceUnavailableException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(OutputCaptureExtension.class)
class GraphDirectorySourceTest {
    private static final JsonMapper JSON = JsonMapper.shared();
    private static final String AUDIENCE = "https://service-iam-v1.dev.chthonios.org";
    private static final String SECRET = "synthetic-directory-secret";
    private static final String ACCESS = "synthetic-access-token";
    private static final String TENANT = "72f988bf-86f1-41af-91ab-2d7cd011db47";
    private static final String ALICE = oid(1), CLOUD = oid(2), GUEST = oid(3), UNLINKED = oid(4), LEFT = oid(5);
    private static final String TEAM = oid(101), SYNCED_GROUP = oid(102), TWIN_A = oid(103), TWIN_B = oid(104),
            HIDDEN = oid(105);

    private record Call(String realm, String operation, String authorization, Map<String, ?> parameters) {}

    private static final class StubIam extends Iam {
        final List<Call> calls = new ArrayList<>();
        Reply token = reply(200, "{\"access_token\":\"" + ACCESS + "\",\"token_type\":\"Bearer\"}");
        Reply identities;

        @Override public Reply call(String realm, String operation, String authorization, Map<String, ?> parameters) {
            calls.add(new Call(realm, operation, authorization, parameters));
            return operation.equals("token") ? token : identities;
        }
    }

    private final WireMockServer graph = new WireMockServer(options().bindAddress("127.0.0.1").dynamicPort());
    private final DefaultCamelContext camel = new DefaultCamelContext();
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final StubIam iam = new StubIam();
    private HttpAdapters adapters;
    private DirectorySource source;

    @BeforeEach void start() throws Exception {
        graph.start();
        String prefix = "chthonios.adapter.http.adapters.entra-graph.";
        var env = new MockEnvironment()
                .withProperty(prefix + "base-url", graph.baseUrl())
                .withProperty(prefix + "base-path", "/v1.0")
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
        warmUp(adapters, "entra-graph", graph);
        iam.identities = linked(Map.of("alice", ALICE, "cloud1", CLOUD, "guest1", GUEST.toUpperCase(), "left", LEFT));
        source = factory().create(new SourceConfiguration("entra", settings()));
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

    private static String oid(int n) { return "0f8fad5b-d9cb-469f-a165-%012x".formatted(n); }

    private static Iam.Reply reply(int status, String body) {
        return new Iam.Reply(status, body == null ? null : JSON.readTree(body));
    }

    private static Iam.Reply linked(Map<String, String> bySubject) {
        return reply(200, bySubject.entrySet().stream().map(e -> entry(e.getKey(), TENANT, e.getValue()))
                .collect(Collectors.joining(",", "[", "]")));
    }

    private static String entry(String subject, String tenant, String oid) {
        return "{\"subject\":\"%s\",\"tenant\":\"%s\",\"oid\":\"%s\"}".formatted(subject, tenant, oid);
    }

    private GraphDirectoryFactory factory() { return new GraphDirectoryFactory(iam, AUDIENCE, adapters); }

    private static Map<String, String> settings() {
        return Map.of("adapter", "entra-graph", "tenant-id", TENANT.toUpperCase(), "iam-provider", "entra",
                "client-id", "user-directory", "client-secret", SECRET);
    }

    private static String user(String id, String name, boolean enabled, String more) {
        return "{\"id\":\"%s\",\"displayName\":\"%s\",\"accountEnabled\":%s%s}".formatted(id, name, enabled, more);
    }

    private static String group(String id, String name, String more) {
        return "{\"id\":\"%s\",\"displayName\":\"%s\"%s}".formatted(id, name, more);
    }

    private static String members(String group) { return "/groups/" + group + "/transitiveMembers/microsoft.graph.user"; }

    /** Serves page {@code n} of a list, with a link to the next one when {@code more}. */
    private void page(String path, int n, boolean more, String... objects) {
        var request = get(urlPathEqualTo("/v1.0" + path));
        request = n == 1 ? request.withQueryParam("$skiptoken", absent())
                : request.withQueryParam("$skiptoken", equalTo("t+/=" + n));
        String link = more ? ",\"@odata.nextLink\":\"https://graph.microsoft.com/v1.0%s?$top=999&$skiptoken=t%%2B%%2F%%3D%d\""
                .formatted(path, n + 1) : "";
        graph.stubFor(request.withHeader("Authorization", equalTo("Bearer synthetic-backend-token"))
                .willReturn(okJson("{\"value\":[" + String.join(",", objects) + "]" + link + "}")));
    }

    private void tenant() {
        page("/users", 1, true,
                user(ALICE, "Alice From Graph", true, ",\"onPremisesSyncEnabled\":true"),
                user(UNLINKED, "Never Signed In", true, ",\"onPremisesSyncEnabled\":null"));
        page("/users", 2, true,
                user(CLOUD.toUpperCase(), "Cloud One", true, """
                        ,"onPremisesSyncEnabled":null,"mail":"cloud1@example.org","jobTitle":"Engineer",
                        "department":"Platform","companyName":"Example","officeLocation":"Sydney",
                        "businessPhones":["+61 2 5550 0000","+61 2 5550 0001"],"mobilePhone":"+61 491 570 006",
                        "manager":{"@odata.type":"#microsoft.graph.user","id":"%s"}""".formatted(ALICE)));
        page("/users", 3, false,
                user(GUEST, "Guest One", true, """
                        ,"onPremisesSyncEnabled":false,"mail":null,"businessPhones":[],
                        "manager":{"id":"%s"}""".formatted(UNLINKED)),
                user(LEFT, "Disabled Person", false, ",\"onPremisesSyncEnabled\":null"));
        page("/groups", 1, true, group(TEAM, "Platform Team", ",\"mail\":\"platform@example.org\""),
                group(SYNCED_GROUP, "Synced", ",\"onPremisesSyncEnabled\":true"), group(TWIN_A, "Twins", ""));
        page("/groups", 2, false, group(TWIN_B, "twins", ""),
                group(HIDDEN, "Hidden", ",\"visibility\":\"HiddenMembership\""));
        // Graph flattens the nested group: cloud1 is a member only through it.
        page(members(TEAM), 1, true, "{\"id\":\"" + ALICE + "\"}", "{\"id\":\"" + UNLINKED + "\"}");
        page(members(TEAM), 2, false, "{\"id\":\"" + CLOUD + "\"}", "{\"id\":\"" + LEFT + "\"}");
    }

    private static Set<String> subjects(DirectoryScan scan) {
        return scan.principals().stream().map(SourcePrincipal::subject).collect(Collectors.toSet());
    }

    private static SourcePrincipal person(DirectoryScan scan, String subject) {
        return scan.principals().stream().filter(p -> p.subject().equals(subject)).findFirst().orElseThrow();
    }

    @Test void cloudAndGuestAccounts(CapturedOutput output) throws Exception {
        tenant();
        var scan = source.scan("staff");

        assertEquals("entra", source.name());
        // Not alice, who is synchronised; not the account that never signed in; not the disabled one.
        assertEquals(Set.of("cloud1", "guest1"), subjects(scan));
        assertEquals(new SourcePrincipal("cloud1", CLOUD, PrincipalKind.PERSON, "Cloud One", "cloud1@example.org",
                "Engineer", "Platform", null, "Example", "Sydney", "+61 2 5550 0000", "+61 491 570 006", "alice"),
                person(scan, "cloud1"));
        var guest = person(scan, "guest1");
        assertEquals(GUEST, guest.anchor());
        assertEquals(PrincipalKind.PERSON, guest.kind());
        assertNull(guest.email());
        assertNull(guest.phone());
        assertNull(guest.manager());

        // A cloud group keeps its synchronised member under the subject LDAP also uses. The rest are left out.
        assertEquals(List.of(new SourceGroup("Platform Team", "platform@example.org", Set.of("alice", "cloud1"))),
                scan.groups());
        for (var untouched : List.of(SYNCED_GROUP, TWIN_A, TWIN_B, HIDDEN)) {
            graph.verify(0, getRequestedFor(urlPathEqualTo("/v1.0" + members(untouched))));
        }

        assertEquals(2, iam.calls.size());
        assertEquals(new Call("staff", "token", Iam.basic("user-directory", SECRET), Map.of("grant_type",
                "client_credentials", "resource", AUDIENCE, "scope", "iam:identities iam:directory")), iam.calls.get(0));
        assertEquals(new Call("staff", "identities", Iam.bearer(ACCESS), Map.of("provider", "entra")),
                iam.calls.get(1));
        graph.verify(getRequestedFor(urlPathEqualTo("/v1.0/users")).withQueryParam("$top", equalTo("500"))
                .withQueryParam("$expand", equalTo("manager($select=id)")));
        // Graph refuses to expand the manager in an advanced query.
        graph.verify(0, getRequestedFor(urlPathEqualTo("/v1.0/users")).withHeader("ConsistencyLevel", matching(".*")));
        graph.verify(2, getRequestedFor(urlPathEqualTo("/v1.0" + members(TEAM)))
                .withHeader("ConsistencyLevel", equalTo("eventual")));
        assertEquals(0, graph.findAll(anyRequestedFor(anyUrl())).stream()
                .filter(request -> !request.getMethod().getName().equals("GET")).count());
        for (var secret : List.of(SECRET, ACCESS, CLOUD, "cloud1@example.org")) {
            assertFalse(output.getAll().contains(secret), secret);
        }
    }

    /** A tenant must never seem to shrink because one answer was missing or malformed. */
    @Test void anythingShortOfACompleteAnswerFailsTheScan() {
        var faults = new LinkedHashMap<String, Runnable>();
        faults.put("page three fails", () -> fault("/users", 3, serverError()));
        faults.put("throttled", () -> fault("/users", 2, aResponse().withStatus(429)));
        faults.put("slow", () -> fault("/users", 3, okJson("{\"value\":[]}").withFixedDelay(6000)));
        faults.put("no list", () -> fault("/users", 2, okJson("{}")));
        faults.put("not JSON", () -> fault("/users", 2, ok("busy")));
        faults.put("no ID", () -> fault("/users", 3, okJson("{\"value\":[{\"accountEnabled\":true}]}")));
        faults.put("no enabled flag", () -> fault("/users", 3, okJson("{\"value\":[{\"id\":\"" + GUEST + "\"}]}")));
        faults.put("endless", () -> fault("/users", 2, okJson("""
                {"value":[],"@odata.nextLink":"https://graph.microsoft.com/v1.0/users?$top=999&$skiptoken=t%2B%2F%3D2"}""")));
        faults.put("another list", () -> fault("/users", 2, okJson("""
                {"value":[],"@odata.nextLink":"https://graph.microsoft.com/v1.0/me?$skiptoken=x"}""")));
        faults.put("groups refused", () -> fault("/groups", 2, aResponse().withStatus(403)));
        faults.put("members fail", () -> fault(members(TEAM), 1, serverError()));
        faults.put("more members fail", () -> fault(members(TEAM), 2, serverError()));
        faults.forEach((name, fault) -> {
            graph.resetAll();
            tenant();
            fault.run();
            var failed = assertThrows(SourceUnavailableException.class, () -> source.scan("staff"), name);
            assertFalse(failed.getMessage().contains(CLOUD), name);
        });
    }

    private void fault(String path, int n, com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder answer) {
        graph.stubFor(get(urlPathEqualTo("/v1.0" + path)).atPriority(1)
                .withQueryParam("$skiptoken", n == 1 ? absent() : equalTo("t+/=" + n)).willReturn(answer));
    }

    @Test void iamFailuresFailTheScanBeforeGraphIsAsked() {
        tenant();
        var answers = new LinkedHashMap<String, Iam.Reply>();
        answers.put("no reply", null);
        answers.put("lacks a scope", reply(403, "{\"error\":\"insufficient_scope\"}"));
        answers.put("unknown provider", reply(400, "{\"error\":\"invalid_request\"}"));
        answers.put("not a list", reply(200, "{}"));
        answers.put("no oid", reply(200, "[{\"subject\":\"cloud1\",\"tenant\":\"" + TENANT + "\"}]"));
        answers.put("another tenant", reply(200, "[" + entry("cloud1", oid(99), CLOUD) + "]"));
        answers.forEach((name, answer) -> {
            iam.identities = answer;
            assertThrows(SourceUnavailableException.class, () -> source.scan("staff"), name);
        });
        iam.token = reply(401, "{\"error\":\"invalid_client\"}");
        assertThrows(SourceUnavailableException.class, () -> source.scan("staff"));
        assertEquals(0, graph.getAllServeEvents().size());
    }

    @Test void anAccountWithTwoSubjectsIsOfferedUnderNeither() throws Exception {
        tenant();
        iam.identities = reply(200, "[" + entry("cloud1", TENANT, CLOUD) + "," + entry("cloud1-old", TENANT, CLOUD)
                + "," + entry("guest1", TENANT, GUEST) + "]");
        assertEquals(Set.of("guest1"), subjects(source.scan("staff")));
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
        extra.put("secret", "x");
        bad.put("extra", extra);
        var tenant = new HashMap<>(settings());
        tenant.put("tenant-id", "contoso.onmicrosoft.com");
        bad.put("tenant", tenant);
        var adapter = new HashMap<>(settings());
        adapter.put("adapter", "../graph");
        bad.put("adapter", adapter);
        bad.forEach((name, settings) -> {
            var refused = assertThrows(IllegalArgumentException.class,
                    () -> factory().create(new SourceConfiguration("entra", settings)), name);
            assertFalse(refused.getMessage().contains(SECRET), name);
        });
        assertThrows(IllegalArgumentException.class, () -> new GraphDirectoryFactory(iam, " ", adapters)
                .create(new SourceConfiguration("entra", settings())));
        assertEquals(0, iam.calls.size());
        assertEquals(0, graph.getAllServeEvents().size());
    }

    @Test void theModuleSuppliesTheGraphTypeWithIamsAudience() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(GraphDirectoryConfiguration.class))
                .withInitializer(context -> {
                    context.getBeanFactory().registerSingleton("iamClient", iam);
                    context.getBeanFactory().registerSingleton("httpAdapters", adapters);
                })
                .withPropertyValues("chthonios.service.iam.audience=https://iam.example.org")
                .run(context -> {
                    tenant();
                    var factory = context.getBean(DirectorySourceFactory.class);
                    assertEquals("graph", factory.type());
                    factory.create(new SourceConfiguration("entra", settings())).scan("staff");
                    assertEquals("https://iam.example.org", iam.calls.getFirst().parameters().get("resource"));
                });
    }
}
