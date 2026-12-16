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
