package org.chthonios;

import org.apache.camel.CamelContext;
import org.apache.camel.spi.CamelEvent;
import org.apache.camel.support.EventNotifierSupport;
import org.chthonios.core.sdk.HttpAdapters;
import org.chthonios.core.sdk.Iam.Reply;
import org.chthonios.core.sdk.Iam;
import org.chthonios.http.bus.HttpAdapterRoutes;
import org.chthonios.http.conf.AdapterCatalog;
import org.chthonios.iac.service.operator.ResourcePublicationOperator;
import org.chthonios.iac.service.publication.PublicationDirectory;
import org.chthonios.knative.api.KnativeApi;
import org.chthonios.knative.conf.KnativeProperties;
import org.chthonios.knative.sdk.Knative;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.TestSocketUtils;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.chthonios.core.bus.Headers.CLI_ARGS;
import static org.chthonios.core.bus.Headers.CLI_CHANNEL;
import static org.chthonios.core.bus.Headers.CLUSTER_PASSPHRASE;
import static org.chthonios.core.bus.Headers.IAM_AUTH_SUBJECT;
import static org.chthonios.core.bus.Headers.IAM_TOKEN;
import static org.chthonios.core.bus.Headers.IAM_OPERATION;
import static org.chthonios.core.bus.Headers.IAM_STATUS;
import static org.chthonios.core.conf.Properties.IAC_QUEUE_URI_PRIVILEGED_FWD_IAC;
import static org.chthonios.core.conf.Properties.IAM_QUEUE_URI_REALMS;
import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Runs the whole deployment without a broker, where the caller's own thread runs the request. */
@SpringBootTest(classes = Application.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "chthonios.cluster.passphrase=peer")
@ActiveProfiles(PROFILE_IN_MEMORY)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class StandaloneRealmsTest {

    @Autowired
    private Iam realms;
    @Value(IAM_QUEUE_URI_REALMS)
    private String queue;
    @Value("${local.server.port}")
    private int port;

    @DynamicPropertySource
    static void freePort(DynamicPropertyRegistry properties) {
        int port = TestSocketUtils.findAvailableTcpPort();
        properties.add("spring.ldap.embedded.port", () -> port);
        int http = TestSocketUtils.findAvailableTcpPort();
        properties.add("server.port", () -> http);
    }

    @Test
    void emptyBundle(@Autowired ApplicationContext context, @Autowired CamelContext camel) {
        assertEquals(1, context.getBeansOfType(HttpAdapters.class).size());
        assertEquals(1, context.getBeansOfType(HttpAdapterRoutes.class).size());
        assertTrue(context.getBean(AdapterCatalog.class).all().isEmpty());
        assertTrue(context.getBean(HttpAdapterRoutes.class).getRouteCollection().getRoutes().isEmpty());
        // LDAP also has an " - Adapter" route, on the separate INBOUND.LDAP destination.
        assertTrue(camel.getRoutes().stream().noneMatch(route -> {
            String uri = route.getEndpoint().getEndpointUri();
            return uri.contains("bus-http.") || uri.matches(".*PRIVILEGED\\.QUEUE\\.ADAPTER\\.[A-Z0-9-]+\\.REQ\\.V1.*");
        }));
    }

    @Test
    void unconfiguredPublicationBeansAreUniqueAndInert(@Autowired ApplicationContext application,
                                                        @Autowired CamelContext camel) {
        assertEquals(1, application.getBeansOfType(Knative.class).size());
        assertEquals(1, application.getBeansOfType(KnativeProperties.class).size());
        assertEquals(1, application.getBeansOfType(PublicationDirectory.Connections.class).size());
        assertEquals(1, application.getBeansOfType(ResourcePublicationOperator.class).size());
        assertTrue(application.getBeansOfType(KnativeApi.class).isEmpty());
        assertFalse(application.containsBean("knativeReceiverChain"));
        assertTrue(camel.getRoutes().stream().noneMatch(route -> route.getId().startsWith("knative-")
                || route.getId().startsWith("IAC - Resource Publication")));
    }

    @Test
    @Order(1)
    void theBusWorksBeforeAnyHttpRequest() throws Exception {
        assertTrue(queue.startsWith("direct:"));
        Reply reply = realms.call("default", "jwks", null, Map.of());
        assertEquals(200, reply.status());
        assertFalse(reply.body().get("keys").isEmpty());
    }

    @Test
    @Order(2)
    void theCallersOwnContextIsUntouched() throws Exception {
        SecurityContext own = new SecurityContextImpl(new TestingAuthenticationToken("outer", "x", "ROLE_ADMIN"));
        SecurityContextHolder.setContext(own);
        try {
            assertEquals(401, realms.call("default", "groups", null, Map.of()).status());
            assertSame(own, SecurityContextHolder.getContext());
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    @Order(3)
    void aMessageMayArriveInsideAnHttpRequest() {
        String body = RestClient.builder().requestFactory(new JdkClientHttpRequestFactory()).build().post()
                .uri("http://localhost:" + port + "/iam/exchange/realms").contentType(MediaType.APPLICATION_JSON)
                .header(CLUSTER_PASSPHRASE, "peer").header(IAM_OPERATION, "discovery").body("{}")
                .exchange((sent, response) -> {
                    assertEquals(200, response.getStatusCode().value());
                    assertEquals("200", response.getHeaders().getFirst(IAM_STATUS));
                    return new String(response.getBody().readAllBytes());
                });
        assertTrue(body.contains("\"issuer\":\"http://localhost:" + port + "/iam/realms/default\""), body);
    }

    @Test
    void browserPagesUseIamTemplatesAndHaveNoBusOperations() throws Exception {
        String html = RestClient.builder().requestFactory(new JdkClientHttpRequestFactory()).build().get()
                .uri("http://localhost:" + port + "/iam/realms/default/login")
                .accept(MediaType.TEXT_HTML).retrieve().body(String.class);
        assertTrue(html.contains("action=\"/iam/realms/default/login\""));
        assertTrue(html.contains("name=\"_csrf\""));
        for (String operation : new String[]{"login", "logout", "signed-out", "assets/login.css", "assets/tentacles.jpeg"}) {
            assertEquals(400, realms.call("default", operation, null, Map.of()).status());
        }
    }

    @Test
    void basicReachesIacAsThatUser(@Autowired CamelContext camel, @Autowired ObjectMapper mapper,
                                   @Value(IAC_QUEUE_URI_PRIVILEGED_FWD_IAC) String uri) throws Exception {
        var destination = camel.getEndpoint(uri);
        var subject = new AtomicReference<String>();
        var observer = new EventNotifierSupport() {
            @Override
            public void notify(CamelEvent event) {
                if (event instanceof CamelEvent.ExchangeSendingEvent sending && destination.equals(sending.getEndpoint())) {
                    subject.set(sending.getExchange().getMessage().getHeader(IAM_AUTH_SUBJECT, String.class));
                }
            }
        };
        camel.getManagementStrategy().addEventNotifier(observer);
        observer.start();
        try {
            RestClient.builder().requestFactory(new JdkClientHttpRequestFactory()).build().get()
                    .uri("http://localhost:" + port + "/cli/")
                    .accept(MediaType.APPLICATION_JSON)
                    .headers(headers -> headers.setBasicAuth("chthonios", "chthonios"))
                    .header(CLI_CHANNEL, "console").header(CLI_ARGS + 1, "ctl").header(CLI_ARGS + 2, "get")
                    .header(CLI_ARGS + 3, "Namespace").header(CLI_ARGS + 4, "-o").header(CLI_ARGS + 5, "json")
                    .exchange((sent, response) -> {
                        assertEquals(200, response.getStatusCode().value());
                        assertFalse(response.getHeaders().containsHeader(IAM_TOKEN));
                        var result = mapper.readTree(response.getBody());
                        assertTrue(result.path(0).path("spec").path("items").isArray());
                        return null;
                    });
            assertEquals("chthonios", subject.get());
        } finally {
            camel.getManagementStrategy().removeEventNotifier(observer);
            observer.stop();
        }
    }

    private String cli(int status, String channel, String content, String... args) {
        return RestClient.builder().requestFactory(new JdkClientHttpRequestFactory()).build().post()
                .uri("http://localhost:" + port + "/cli/").contentType(MediaType.TEXT_PLAIN).accept(MediaType.TEXT_PLAIN)
                .headers(headers -> {
                    headers.setBasicAuth("chthonios", "chthonios");
                    headers.set(CLI_CHANNEL, channel);
                    for (int i = 0; i < args.length; i++) headers.set(CLI_ARGS + (i + 1), args[i]);
                })
                .body(content)
                .exchange((sent, response) -> {
                    String body = new String(response.getBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                    assertEquals(status, response.getStatusCode().value(), String.join(" ", args) + ": " + body);
                    return body;
                });
    }

    private String ctl(String... args) {
        return cli(200, "console", "-", args);
    }

    @Test
    void ctlManagesResourcesThroughIac() {
        // IAC records revisions only where a policy says so.
        cli(200, "console", """
                apiVersion: iac.chthonios.org/v1
                kind: ResourceLogPolicy
                metadata: {namespace: cli-lab, name: keep}
                spec: {duration: 7d}
                ---
                apiVersion: iac.chthonios.org/v1
                kind: ResourceLogPolicyBinding
                metadata: {namespace: cli-lab, name: keep}
                spec:
                  rules:
                    - {apiGroups: [iac.chthonios.org], resources: [Resource], verbs: [create, update, delete]}
                  policyRef: {kind: ResourceLogPolicy, name: keep, apiGroup: iac.chthonios.org}
                """, "ctl", "apply", "-f", "-", "-i", "yaml");
        String resources = """
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata: {namespace: cli-lab, name: one}
                spec: {width: 1}
                ---
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata:
                  namespace: cli-lab
                  name: child
                  annotations: {iac.chthonios.org/parent-resource: iac.chthonios.org/v1/cli-lab/Resource/one}
                spec: {width: 2}
                """;
        cli(200, "console", resources, "ctl", "apply", "-f", "-", "-i", "yaml", "--dry-run");
        assertFalse(ctl("ctl", "get", "Resource", "-n", "cli-lab").contains("/one"));
        cli(200, "console", resources, "ctl", "apply", "-f", "-", "-i", "yaml");

        assertTrue(ctl("ctl", "get", "Resource", "one", "-n", "cli-lab").contains("/one"));
        String page = ctl("ctl", "get", "Resource", "-n", "cli-lab", "--sort", "name:desc", "--limit", "1");
        assertTrue(page.contains("/one") && !page.contains("/child"), page);
        assertTrue(ctl("ctl", "get", "all", "-n", "cli-lab").contains("Resource/child"));
        assertTrue(ctl("ctl", "children", "Resource/one", "Resource", "-n", "cli-lab").contains("/child"));
        assertTrue(ctl("ctl", "parent", "Resource/child", "-n", "cli-lab").contains("/one"));
        cli(400, "console", "-", "ctl", "get", "Resource", "-n", "cli-lab", "--sort", "nonsense");
        cli(404, "console", "-", "ctl", "get", "Resource/missing", "-n", "cli-lab");

        ctl("ctl", "label", "Resource/one", "team=a", "tier=b", "-n", "cli-lab", "--dry-run");
        assertFalse(ctl("ctl", "get", "Resource", "-l", "team=a", "-n", "cli-lab").contains("/one"));
        assertTrue(cli(200, "slack", "-", "ctl", "label", "Resource/one", "team=a", "tier=b", "-n", "cli-lab")
                .contains("Labelled Resource/one"));
        assertTrue(ctl("ctl", "get", "Resource", "-l", "team=a,tier=b", "-n", "cli-lab").contains("/one"));
        ctl("ctl", "annotate", "Resource/one", "note=x=y", "-n", "cli-lab");
        assertTrue(ctl("ctl", "get", "Resource/one", "-n", "cli-lab", "-o", "json").contains("x=y"));
        String history = ctl("ctl", "history", "Resource/one", "-n", "cli-lab");
        assertTrue(history.startsWith("REVISION") && history.lines().count() >= 3, history);
        assertEquals(2, ctl("ctl", "history", "Resource/one", "-n", "cli-lab", "--to-revision", "1").lines().count());
        assertEquals(history, ctl("ctl", "history", "Resource/one", "-n", "cli-lab", "--since", "1h"));
        assertTrue(ctl("ctl", "history", "Resource/one", "-n", "cli-lab", "--until", "1h").startsWith("No revisions"));

        cli(200, "console", """
                apiVersion: iac.chthonios.org/v1
                kind: Resource
                metadata: {namespace: cli-lab, name: adopted}
                spec: {width: 3}
                """, "ctl", "apply", "-f", "-", "-i", "yaml", "--parent", "Resource/one", "--parent-namespace", "cli-lab");
        assertTrue(ctl("ctl", "parent", "Resource/adopted", "-n", "cli-lab").contains("/one"));
        // Requests carry no code unless a server allows it, over the bus as well as HTTP.
        for (String[] code : List.of(
                new String[]{"ctl", "transform", "Resource/adopted", "groovy(body.spec.width = 9; body)", "-n", "cli-lab"},
                new String[]{"ctl", "get", "Resource", "--field-selector", "groovy(true)", "-n", "cli-lab"})) {
            assertTrue(cli(400, "console", "-", code).contains("does not accept expressions"));
        }
        assertFalse(ctl("ctl", "get", "Resource/adopted", "-n", "cli-lab", "-o", "json").replace(" ", "").contains("\"width\":9"));

        ctl("ctl", "move", "Resource/one", "two", "-n", "cli-lab");
        cli(404, "console", "-", "ctl", "get", "Resource/one", "-n", "cli-lab");
        assertTrue(ctl("ctl", "delete", "Resource", "-n", "cli-lab", "-l", "team=a").contains("/two"));
        assertTrue(ctl("ctl", "delete", "Resource", "-n", "cli-lab", "-l", "team=a", "--yes").contains("/two"));
        cli(404, "console", "-", "ctl", "get", "Resource/two", "-n", "cli-lab");
        // The child followed its parent through the move, so it went with it.
        cli(404, "console", "-", "ctl", "get", "Resource/child", "-n", "cli-lab");
        assertTrue(ctl("ctl", "delete", "all", "-n", "cli-lab").contains("ResourceLogPolicy/keep"));
        assertTrue(ctl("ctl", "delete", "ResourceLogPolicyBinding/keep", "-n", "cli-lab").startsWith("Deleted"));
    }

    @Test
    void theOtherCommandsWorkThroughTheirServices() {
        assertEquals("Stored colour.", ctl("cache", "put", "-n", "cli-lab", "-k", "colour", "blue"));
        assertEquals("blue", ctl("cache", "get", "-n", "cli-lab", "-k", "colour"));
        assertEquals("blue", ctl("cache", "remove", "-n", "cli-lab", "-k", "colour"));
        assertEquals("", ctl("cache", "get", "-n", "cli-lab", "-k", "colour"));
        String key = cli(200, "console", "hunter2", "cache", "stash", "-f", "-");
        assertTrue(cli(200, "slack", "-", "cache", "unstash", "-k", key).contains("hunter2"));
        cli(404, "console", "-", "cache", "unstash", "-k", key);

        ctl("datastore", "put", "-n", "cli-lab", "-p", "pass", "-k", "colour", "blue");
        assertEquals("blue", ctl("datastore", "get", "-n", "cli-lab", "-p", "pass", "-k", "colour"));
        assertFalse(ctl("datastore", "sequence", "-n", "cli-lab", "-p", "pass", "--mnemonic", "--random").isBlank());
        assertFalse(ctl("datastore", "mnemonic").isBlank());
        assertTrue(ctl("datastore", "clear", "-n", "cli-lab", "-p", "pass").contains("1 value "));
        ctl("datastore", "clear", "-n", "cli-lab", "-p", "pass", "--yes");
        assertEquals("{}", ctl("datastore", "map", "-n", "cli-lab", "-p", "pass").replaceAll("\\s", ""));

        for (String algorithm : new String[]{"HS256", "RS256"}) {
            String token = ctl("jwt", "issue", "-i", "cli-lab", "-p", "pass", "-a", algorithm, "-s", "ann",
                    "--expiration", "5m", "--claim", "team=a");
            String verified = ctl("jwt", "verify", "-i", "cli-lab", "-p", "pass", "-a", algorithm, token);
            assertTrue(verified.contains("ann") && verified.contains("team"), verified);
        }
        String expired = ctl("jwt", "issue", "-i", "cli-lab", "-p", "pass", "--expiration", "2020-01-01T00:00:00Z");
        cli(403, "console", "-", "jwt", "verify", "-i", "cli-lab", "-p", "pass", expired);
        assertTrue(cli(200, "slack", "-", "jwt", "verify", "-i", "cli-lab", "-p", "pass", expired).contains("Not valid"));
        String publicKey = ctl("jwt", "keys", "-i", "cli-lab", "-p", "pass", "-a", "RS256");
        assertTrue(publicKey.contains("PUBLIC KEY") && !publicKey.contains("PRIVATE KEY"), publicKey);
        assertTrue(ctl("jwt", "keys", "-i", "cli-lab", "-p", "pass", "-a", "RS256", "--private").contains("PRIVATE KEY"));

        assertEquals("Ok", ctl("health"));
        assertTrue(ctl("versions").startsWith("AUDIENCE"));
    }
}

/** The combined deployment also serves IAM and IAC alongside the receiver. */
@SpringBootTest(classes = Application.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1",
        "chthonios.passphrase=test-only",
        "chthonios.service.knative.receiver.enabled=true",
        "chthonios.service.knative.receiver.grants[0].source=urn:reviewer",
        "chthonios.service.knative.receiver.grants[0].authorization=Bearer trigger"
})
@ActiveProfiles(PROFILE_IN_MEMORY)
@DirtiesContext
class StandaloneReceiverTest {
    @DynamicPropertySource
    static void freePort(DynamicPropertyRegistry properties) {
        int http = TestSocketUtils.findAvailableTcpPort();
        properties.add("server.port", () -> http);
        int ldap = TestSocketUtils.findAvailableTcpPort();
        properties.add("spring.ldap.embedded.port", () -> ldap);
        for (String service : List.of("iam", "iac", "datastore")) {
            properties.add("chthonios.service." + service + ".db.jdbc-url", () ->
                    "jdbc:h2:mem:receiver-" + service + ";INIT=CREATE SCHEMA IF NOT EXISTS " + service
                            + "\\;SET SCHEMA " + service);
        }
    }

    @Test
    void brokerCredentialsOnlyAuthenticateIngress(@Value("${local.server.port}") int port) {
        var client = RestClient.builder().baseUrl("http://127.0.0.1:" + port)
                .requestFactory(new JdkClientHttpRequestFactory()).build();
        for (String source : List.of("urn:reviewer", "urn:other")) {
            int status = client.post().uri("/knative/events").contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", "Bearer trigger").header("ce-specversion", "1.0")
                    .header("ce-id", "test").header("ce-source", source).header("ce-type", "review.completed")
                    .body("{}").exchange((request, response) -> response.getStatusCode().value());
            assertEquals("urn:reviewer".equals(source) ? 202 : 403, status);
        }
        int status = client.post().uri("/iac/resources").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer trigger").body("{}")
                .exchange((request, response) -> response.getStatusCode().value());
        assertEquals(401, status);
    }
}
