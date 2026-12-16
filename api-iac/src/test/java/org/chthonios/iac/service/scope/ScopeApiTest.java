package org.chthonios.iac.service.scope;

import org.apache.camel.ProducerTemplate;
import org.chthonios.core.auth.TokenChecker;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.iac.AbstractIacServiceTest;
import org.chthonios.iac.sdk.Resources;
import org.chthonios.iac.model.core.CreateResourcesRequest;
import org.chthonios.core.lang.RemoteException;
import org.chthonios.iac.service.ResourceRegistry;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.*;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.TestSocketUtils;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLFactory;

import java.net.URI;
import java.net.http.*;
import java.util.*;

import static org.chthonios.core.bus.Headers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.doReturn;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "chthonios.camel.master.enabled=false",
        "chthonios.service.iac.scope.compatible-writers=scope-v1",
        "chthonios.service.iac.scope.issuer=test",
        "chthonios.service.iac.scope.domain=one",
        "chthonios.service.iac.internal.queue.uri=direct:scope-test",
        "chthonios.service.iac.uri.sdk=direct:scope-test",
        "chthonios.service.iac.privileged.consumer.queue.uri=direct:scope-checked",
        "chthonios.service.iac.privileged.producer.queue.uri.fwd.iac=direct:scope-checked"
})
@ActiveProfiles("in-memory")
@DirtiesContext
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ScopeApiTest extends AbstractIacServiceTest {
    static final String API = "iac.chthonios.org/v1";
    static final String BASIS = "x-chth-iac-basis", ID = "x-chth-iac-operation-id";
    static final String OBSERVE = "/kinds/ResourceScope/-/observe?apiVersion=" + API;
    static final String PAGE = "/namespaces/default/ResourceScope/ledger/-/enumerate?apiVersion=" + API;
    static final String ADDRESS = """
            {"apiVersion":"iac.chthonios.org/v1","kind":"ResourceScope","name":"ledger","namespace":""}""";
    static final String SCOPES = "{\"scopes\":[" + ADDRESS + "]}";
    static final String DECLARATION = """
            {"apiVersion":"iac.chthonios.org/v1","kind":"ResourceScope","metadata":{"name":"ledger"},
             "spec":{"select":{"rules":[{"apiVersion":"iac.chthonios.org/v1","kind":"Namespace","namespaces":["default"]}]}}}""";
    static final String DECISION = """
            {"apiVersion":"iac.chthonios.org/v1","kind":"Namespace","metadata":{"name":"decision"}}""";

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry properties) {
        int ldap = TestSocketUtils.findAvailableTcpPort();
        properties.add("spring.ldap.embedded.port", () -> ldap);
        for (String service : List.of("iam", "iac", "datastore")) {
            properties.add("chthonios.service." + service + ".db.jdbc-url", () ->
                    "jdbc:h2:mem:scope-api-" + service + ";INIT=CREATE SCHEMA IF NOT EXISTS " + service
                            + "\\;SET SCHEMA " + service);
        }
    }

    @LocalServerPort int port;
    @Autowired ResourceRegistry registry;
    @Autowired Resources sdk;
    @Autowired ProducerTemplate camel;
    @Autowired GenerationActivation recovery;
    @MockitoSpyBean TokenChecker tokens;
    private final HttpClient client = HttpClient.newHttpClient();

    @Autowired ScopeApiTest(ObjectMapper mapper, YAMLFactory factory) { super(mapper, factory); }

    @Override @BeforeEach public void loadFixtures() throws Exception {
        ThreadLocalState.clear();
        for (String user : List.of("admin","reader","operator")) {
            doReturn(new AuthenticationDetails("default", user, List.of(), List.of(
                    user.equals("reader") ? "iac:read" : "iac:write"), null, List.of(), Long.MAX_VALUE))
                    .when(tokens).check(user);
        }
    }

    @AfterEach void close() { client.close(); ThreadLocalState.clear(); }

    private HttpResponse<String> post(String path, String body, String... headers) throws Exception {
        return postAs("admin",path,body,headers);
    }

    private HttpResponse<String> postAs(String user, String path, String body, String... headers) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Authorization","Bearer "+user).header("Content-Type","application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (headers.length != 0) request.headers(headers);
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test void registry() throws Exception {
        for (String kind : List.of("ResourceScope","ResourceScopeBinding","ResourceScopePolicy","ResourceScopePolicyBinding")) {
            assertEquals(kind, registry.getResourceType(API,kind).getSimpleName());
            assertEquals(kind, registry.getCanonicalKind(kind.toLowerCase(Locale.ROOT)));
            registry.confirmVerbSupported(API, kind, "create");
            assertThrows(org.chthonios.core.lang.BadRequestException.class,
                    () -> registry.confirmVerbSupported(API, kind, "store"));
        }
        for (String verb : List.of("observe","enumerate","condition","coverage","selectAcrossNamespaces"))
            registry.confirmVerbSupported(API,"ResourceScope",verb);
        var global = registry.convertResourceType(fromJson(DECLARATION)).getMetadata().getNamespace();
        assertEquals("", global);
        assertEquals(global, registry.convertResourceType(fromJson(DECLARATION.replace("\"name\":",
                "\"namespace\":\"default\",\"name\":"))).getMetadata().getNamespace());
    }

    private void apply(String resource) throws Exception {
        var reply = post("/resources",resource);
        assertEquals(200,reply.statusCode(),reply.body());
    }

    private void protect() throws Exception {
        apply("""
                {"apiVersion":"iac.chthonios.org/v1","kind":"ResourceScopeBinding","metadata":{"name":"share"},
                 "spec":{"source":%s,"namespace":"two"}}
                """.formatted(ADDRESS));
        apply("""
                {"apiVersion":"iac.chthonios.org/v1","kind":"ResourceScopePolicy","metadata":{"name":"gate"},
                 "spec":{"required":[%s]}}
                """.formatted(ADDRESS));
        var binding = """
                {"apiVersion":"iac.chthonios.org/v1","kind":"ResourceScopePolicyBinding","metadata":{"name":"attach"},
                 "spec":{"policy":{"apiVersion":"iac.chthonios.org/v1","kind":"ResourceScopePolicy","name":"gate"},
                         "rules":[{"verb":"*","target":{"apiVersion":"iac.chthonios.org/v1","kind":"Namespace"},
                                   "namespace":"default","name":"decision"}]}}
                """;
        assertEquals(400,post("/resources",binding.replace("Namespace","resource-scope")).statusCode());
        apply(binding);
        var missing = post("/resources",DECISION);
        assertEquals(409,missing.statusCode());
        assertEquals("InvalidBasis",objectMapper.readTree(missing.body()).required("error").asString());
    }

    private void rootOnly() throws Exception {
        apply("""
                {"apiVersion":"rbac.chthonios.org/v1","kind":"Role","metadata":{"name":"owner"},
                 "spec":{"rules":[{"apiGroups":["*"],"resources":["*"],"verbs":["*"]}]}}
                """);
        apply("""
                {"apiVersion":"rbac.chthonios.org/v1","kind":"RoleBinding","metadata":{"name":"owner"},
                 "spec":{"subjects":[{"kind":"User","name":"admin","apiGroup":"rbac.chthonios.org"}],
                         "roleRef":{"kind":"Role","name":"owner","apiGroup":"rbac.chthonios.org"}}}
                """);
    }

    private void revokeCondition() throws Exception {
        apply("""
                {"apiVersion":"rbac.chthonios.org/v1","kind":"Role","metadata":{"name":"restricted"},
                 "spec":{"rules":[{"apiGroups":["*"],"resources":["*"],"verbs":["create","update","store","get","list","observe"]}]}}
                """);
        apply("""
                {"apiVersion":"rbac.chthonios.org/v1","kind":"RoleBinding","metadata":{"name":"restricted"},
                 "spec":{"subjects":[{"kind":"User","name":"admin","apiGroup":"rbac.chthonios.org"}],
                         "roleRef":{"kind":"Role","name":"restricted","apiGroup":"rbac.chthonios.org"}}}
                """);
        apply("""
                {"apiVersion":"rbac.chthonios.org/v1","kind":"RoleBinding","metadata":{"name":"root"},
                 "spec":{"subjects":[{"kind":"User","name":"root","apiGroup":"rbac.chthonios.org"}],
                         "roleRef":{"kind":"Role","name":"owner","apiGroup":"rbac.chthonios.org"}}}
                """);
        var delete = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port
                + "/namespaces/default/RoleBinding/owner?apiVersion=rbac.chthonios.org/v1"))
                .header("Authorization","Bearer admin").DELETE().build();
        assertEquals(200,client.send(delete,HttpResponse.BodyHandlers.ofString()).statusCode());
    }

    private Map<String,String> labels(String api) throws Exception {
        return registry.getResourceRepository().queryResource(api, "Twin", "lab", "same").getMetadata().getLabels();
    }

    private void installTwins() throws Exception {
        for (String group : List.of("first","second")) {
            apply("""
                    {"apiVersion":"iac.chthonios.org/v1","kind":"CustomResourceDefinition",
                     "metadata":{"name":"%1$s-test-v1-Twin"},
                     "spec":{"apiVersion":"%1$s.test/v1","kind":"Twin","verbs":["create","update","get","list"]}}
                    """.formatted(group));
            apply("""
                    {"apiVersion":"%s.test/v1","kind":"Twin","metadata":{"name":"same","namespace":"lab",
                     "labels":{"owner":"original"}},"spec":{}}
                    """.formatted(group));
        }
    }

    @Test @Order(1) void keyedLabelsStayQualified() throws Exception {
        installTwins();
        String first = "first.test/v1", second = "second.test/v1";
        apply(DECLARATION.replace("ledger","twins"));
        for (int i = 0; i < 12; i++) recovery.recover();
        var basis = objectMapper.readTree(post(OBSERVE,SCOPES.replace("ledger","twins")).body())
                .required("token").asString();
        var http = post("/namespaces/lab/Twin/same/-/labels?key=owner&apiVersion=" + first,
                "\"http\"", BASIS,basis,ID,"label-http");
        assertEquals(200,http.statusCode());
        assertEquals("http",labels(first).get("owner"));
        assertEquals("original",labels(second).get("owner"));
        var sdkResult = sdk.label(Map.of(IAM_TOKEN,"admin",BASIS,basis,ID,"label-sdk"),second,"lab","Twin",
                "same","owner",new CreateResourcesRequest("sdk"),false);
        assertEquals("label-sdk",objectMapper.valueToTree(sdkResult.getBody()).required("operationId").asString());
        assertEquals("http",labels(first).get("owner"));
        assertEquals("sdk",labels(second).get("owner"));
        ThreadLocalState.headers.get().put(IAM_AUTH_DETAILS,objectMapper.writeValueAsString(tokens.check("admin")));
        registry.getResourceService().label(first,"lab","Twin","same","owner","service",false,
                org.chthonios.iac.model.core.ResourceSelectors.emptySet());
        assertEquals("service",labels(first).get("owner"));
        assertEquals("sdk",labels(second).get("owner"));
    }

    @Test @Order(2) void malformedConditionsNeverWrite() throws Exception {
        var original = DECISION.replace("decision","unprotected");
        var changed = original.replace("\"name\":", "\"labels\":{\"owner\":\"changed\"},\"name\":");
        apply(original);
        var repository = registry.getResourceRepository();
        var before = objectMapper.valueToTree(repository.queryResource(API,"Namespace","","unprotected"));
        var input = new CreateResourcesRequest(fromJson(changed));
        var options = Map.of(IAM_TOKEN,"admin",IAC_VERB,"insert-or-update",ID,"incomplete-sdk");
        assertAll(
                () -> assertEquals(400,post("/resources?" + BASIS + "=invalid",changed).statusCode()),
                () -> assertEquals(400,post("/resources?" + ID.toUpperCase(Locale.ROOT) + "=query",changed).statusCode()),
                () -> assertEquals(400,post("/resources",changed,ID,"incomplete-http").statusCode()),
                () -> assertEquals(400,post("/resources",changed,BASIS,"invalid").statusCode()),
                () -> assertThrows(org.chthonios.core.lang.BadRequestException.class, () -> sdk.conditional(options,input)),
                () -> {
                    var response = camel.requestBodyAndHeaders("direct:scope-test",objectMapper.writeValueAsString(input),
                            Map.of(IAM_TOKEN,"admin",IAC_VERB,"insert-or-update",ID,"incomplete-camel"),String.class);
                    assertEquals("InvalidRequest",objectMapper.readTree(response).required("error").asString());
                },
                () -> assertEquals(before,objectMapper.valueToTree(repository.queryResource(API,"Namespace","","unprotected"))));
    }

    private void protectedMoves(String basis) throws Exception {
        var first = "first.test/v1";
        var second = "second.test/v1";
        var http = post("/namespaces/lab/Twin/same/to/lab/http?apiVersion="+first,"",BASIS,basis,ID,"move-http");
        assertEquals(200,http.statusCode(),http.body());
        assertEquals("original",labels(second).get("owner"));
        var moved = sdk.move(Map.of(IAM_TOKEN,"admin",BASIS,basis,ID,"move-sdk"),first,"lab","Twin","http","lab","sdk");
        assertEquals("move-sdk",objectMapper.valueToTree(moved.getBody()).required("operationId").asString());
        ThreadLocalState.headers.get().put(IAM_AUTH_DETAILS,objectMapper.writeValueAsString(tokens.check("admin")));
        var service = registry.getResourceService();
        service.move(first,"lab","Twin","sdk","lab","same");
        assertEquals("original",labels(first).get("owner"));
        assertEquals("original",labels(second).get("owner"));
        assertThrows(InvalidBasis.class, () -> service.label(API,"","Namespace","decision","owner","denied",false,
                org.chthonios.iac.model.core.ResourceSelectors.emptySet()));
    }

    private void conditionalTransition(String otherBasis) throws Exception {
        apply("""
                {"apiVersion":"iac.chthonios.org/v1","kind":"ResourceScopePolicyBinding","metadata":{"name":"transition"},
                 "spec":{"policy":{"apiVersion":"iac.chthonios.org/v1","kind":"ResourceScopePolicy","name":"GATE"},
                         "rules":[{"verb":"create","target":{"apiVersion":"iac.chthonios.org/v1","kind":"Namespace"},
                                   "namespace":"default","name":"Transition","after":{"presence":"Present"}}]}}
                """);
        var body = DECISION.replace("decision","transition");
        for (String preview : List.of("false","true")) {
            var http = post("/resources?dryRun="+preview, body, BASIS,otherBasis,ID,"transition-http");
            var reply = camel.requestBodyAndHeaders("direct:scope-test",
                    objectMapper.writeValueAsString(new CreateResourcesRequest(fromJson(body))),
                    Map.of(IAM_TOKEN,"admin",IAC_VERB,"insert-or-update",BASIS,otherBasis,
                            ID,"transition-bus",IAC_DRY_RUN,preview), String.class);
            assertAll(() -> assertEquals(409,http.statusCode(),http.body()),
                    () -> assertEquals("InvalidBasis",objectMapper.readTree(reply).path("error").asString(),reply));
        }
    }

    private void namedPermissions() throws Exception {
        apply("""
                {"apiVersion":"rbac.chthonios.org/v1","kind":"Role","metadata":{"name":"operator"},
                 "spec":{"rules":[{"apiGroups":["iac.chthonios.org"],
                   "resources":["ResourceScope","ResourceScopeBinding","ResourceScopePolicy","ResourceScopePolicyBinding"],
                   "resourceNames":["named"],"verbs":["get","create","update","delete","store"]},
                   {"apiGroups":["iac.chthonios.org"],"resources":["ResourceScope"],
                    "resourceNames":["blocked"],"verbs":["get","create","store"]},
                   {"apiGroups":["iac.chthonios.org"],"resources":["Namespace"],"verbs":["reindex","update"]}]}}
                """);
        apply("""
                {"apiVersion":"rbac.chthonios.org/v1","kind":"RoleBinding","metadata":{"name":"operator"},
                 "spec":{"subjects":[{"kind":"User","name":"operator","apiGroup":"rbac.chthonios.org"}],
                         "roleRef":{"kind":"Role","name":"operator","apiGroup":"rbac.chthonios.org"}}}
                """);
        assertEquals(403,postAs("operator","/resources",DECLARATION.replace("ledger","blocked")).statusCode());
        assertThrows(org.chthonios.core.lang.ResourceNotFoundException.class, () ->
                registry.getResourceRepository().queryResource(API,"ResourceScope","","blocked"));
        var body = DECLARATION.replace("ledger","named");
        var created = postAs("operator","/resources",body);
        assertEquals(200,created.statusCode(),created.body());
        var saved = registry.getResourceRepository().queryResource(API,"ResourceScope","","named");
        saved.getMetadata().setLabels(Map.of("tested","yes"));
        var updated = postAs("operator","/resources",objectMapper.writeValueAsString(saved));
        assertEquals(200,updated.statusCode(),updated.body());
        assertEquals("yes",registry.getResourceRepository().queryResource(API,"ResourceScope","","named")
                .getMetadata().getLabels().get("tested"));
        var delete = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port
                + "/namespaces/default/ResourceScope/named?apiVersion=" + API))
                .header("Authorization","Bearer operator").DELETE().build();
        assertEquals(200,client.send(delete,HttpResponse.BodyHandlers.ofString()).statusCode());
        assertThrows(org.chthonios.core.lang.ResourceNotFoundException.class, () ->
                registry.getResourceRepository().queryResource(API,"ResourceScope","","named"));
    }

    @Test void entryPoints() throws Exception {
        var applied = post("/resources", DECLARATION);
        assertEquals(200, applied.statusCode(), applied.body());
        assertFalse(applied.body().contains("generation"));
        assertEquals(400, post("/resources", DECLARATION.replace("\"rules\":","\"typo\":1,\"rules\":")).statusCode());
        protect();
        apply(DECLARATION.replace("ledger","other"));
        for (int i = 0; i < 12; i++) recovery.recover();
        var other = objectMapper.readTree(post(OBSERVE,SCOPES.replace("ledger","other")).body()).required("token").asString();
        conditionalTransition(other);
        var observed = post(OBSERVE, SCOPES);
        assertEquals(200, observed.statusCode());
        var vector = objectMapper.readTree(observed.body());
        assertEquals(Set.of("context","entries","token","expiresAt"), vector.propertyNames());
        var handle = vector.required("token").asString();
        var sdkView = sdk.observe(new HashMap<>(Map.of(IAM_TOKEN,"reader")), fromJson(SCOPES));
        assertEquals(vector.get("entries"),objectMapper.valueToTree(sdkView.getBody()).get("entries"));
        var page = post(PAGE, "{\"limit\":1}", BASIS,handle);
        assertEquals(200, page.statusCode());
        var reply = camel.requestBodyAndHeaders("direct:scope-test", "{\"limit\":1}",
                Map.of(IAM_TOKEN,"admin",IAC_API_VERSION,API,IAC_KIND,"ResourceScope",IAC_VERB,"enumerate",
                        IAC_NAMESPACE,"default",IAC_NAME,"ledger",BASIS,handle), String.class);
        assertEquals(objectMapper.readTree(page.body()).get("members"),objectMapper.readTree(reply).get("members"));
        var terminal = sdk.enumerate(Map.of(IAM_TOKEN,"admin",BASIS,handle),"default","ledger",Map.of("limit",128));
        var complete = objectMapper.valueToTree(terminal.getBody());
        assertEquals(Set.of("coverage","members"), complete.propertyNames());
        assertEquals("complete",complete.required("coverage").asString());
        var firstMember = complete.required("members").get(0);
        assertEquals(Set.of("address","revision","body","digest"),firstMember.propertyNames());
        assertEquals(Set.of("apiVersion","kind","namespace","name"),firstMember.required("address").propertyNames());
        assertFalse(firstMember.required("body").has("id"));
        var preview = post("/resources?dryRun=false&drRun=true", DECISION, BASIS,handle,ID,"commit");
        assertEquals(200, preview.statusCode());
        assertTrue(objectMapper.readTree(preview.body()).required("dryRun").asBoolean());
        var opts = Map.of(IAM_TOKEN,"admin",IAC_VERB,"insert-or-update",BASIS,handle,ID,"sdk",IAC_DRY_RUN,"true");
        var input = new CreateResourcesRequest(fromJson(DECISION));
        var dryRun = sdk.conditional(opts,input);
        assertFalse(dryRun.getHeaders().containsKey(BASIS));
        var duplicates = new HashMap<>(opts);
        duplicates.put(BASIS.toUpperCase(Locale.ROOT),handle);
        assertThrows(org.chthonios.core.lang.BadRequestException.class, () -> sdk.conditional(duplicates,input));
        var forged = new HashMap<>(opts);
        forged.remove(IAM_TOKEN);
        forged.put(IAM_AUTH_DETAILS,objectMapper.writeValueAsString(tokens.check("admin")));
        assertEquals("Unauthorized",assertThrows(RemoteException.class, () -> sdk.conditional(forged,input)).getMessage());
        assertTrue(objectMapper.valueToTree(dryRun.getBody()).required("dryRun").asBoolean());
        var committed = post("/resources", DECISION, BASIS,handle,ID,"commit");
        assertEquals(200, committed.statusCode());
        assertEquals("commit",objectMapper.readTree(committed.body()).required("operationId").asString());
        assertEquals(committed.body(), post("/resources", DECISION, BASIS,handle,ID,"commit").body());
        assertEquals(409, post("/resources", DECISION, BASIS,handle,ID,"other").statusCode());
        assertEquals(400, post("/resources", DECISION, BASIS,handle,BASIS,handle,ID,"other").statusCode());
        assertEquals(409,post(PAGE,"{\"limit\":1}",BASIS,handle).statusCode());
        assertEquals(400,post(OBSERVE,SCOPES,BASIS,handle).statusCode());
        assertEquals(400,post(OBSERVE,SCOPES.replace("scopes","caller")).statusCode());
        assertEquals(400,post("/namespaces/default/ResourceScope/ledger/observe?apiVersion="+API,SCOPES).statusCode());
        assertEquals(400, post(PAGE,"{\"limit\":1,\"limit\":2}",BASIS,handle).statusCode());
        assertEquals(400, post(OBSERVE+"&apiVersion="+API,SCOPES).statusCode());
        assertEquals(400, post(PAGE,"{\"limit\":1}",BASIS,handle+","+handle).statusCode());
        assertTrue(observed.headers().firstValue("Cache-Control").orElseThrow().contains("no-store"));
        assertTrue(page.headers().firstValue(BASIS).isEmpty());
        assertTrue(committed.headers().firstValue(BASIS).isEmpty());
        assertFalse(committed.body().contains(handle));
        assertEquals(409,post("/resources",DECISION+" ",BASIS,handle,ID,"commit").statusCode());
        installTwins();
        rootOnly();
        namedPermissions();
        var denied = assertThrows(RemoteException.class, () -> sdk.observe(Map.of(IAM_TOKEN,"reader"),fromJson(SCOPES)));
        assertEquals("InvalidBasis",denied.getMessage());
        var fresh = objectMapper.readTree(post(OBSERVE,SCOPES).body()).required("token").asString();
        protectedMoves(fresh);
        var sdkOptions = new HashMap<>(opts);
        sdkOptions.put(BASIS,fresh);
        sdkOptions.put(IAC_DRY_RUN,"false");
        var sdkInput = new CreateResourcesRequest(fromJson(DECISION.replace("decision","second")));
        var sdkReceipt = sdk.conditional(sdkOptions,sdkInput);
        assertEquals("sdk",objectMapper.valueToTree(sdkReceipt.getBody()).required("operationId").asString());
        assertEquals(sdkReceipt.getBody(),sdk.conditional(sdkOptions,sdkInput).getBody());
        assertEquals(committed.body(), post("/resources", DECISION, BASIS,handle,ID,"commit").body());
        revokeCondition();
        var replay = post("/resources", DECISION, BASIS,handle,ID,"commit");
        assertEquals(409,replay.statusCode());
        assertEquals("InvalidBasis",objectMapper.readTree(replay.body()).required("error").asString());
        var latest = objectMapper.readTree(post(OBSERVE,SCOPES).body()).required("token").asString();
        assertEquals(409, post("/resources",DECISION,BASIS,latest,ID,"denied").statusCode());
    }
}
