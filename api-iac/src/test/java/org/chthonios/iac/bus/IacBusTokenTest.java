package org.chthonios.iac.bus;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.factories.DefaultJWSSignerFactory;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.apache.camel.CamelContext;
import org.apache.camel.Exchange;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.spi.CamelEvent;
import org.apache.camel.support.EventNotifierSupport;
import org.chthonios.core.api.AbstractApi;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.core.lang.InteractiveLoginRequiredException;
import org.chthonios.core.lang.InvalidCredentialException;
import org.chthonios.core.lang.RemoteException;
import org.chthonios.core.lang.ServiceUnavailableException;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.core.sdk.Iam;
import org.chthonios.iac.AbstractIacServiceTest;
import org.chthonios.iac.api.RequestExpressions;
import org.chthonios.iac.model.core.CreateResourcesRequest;
import org.chthonios.iac.model.core.ResourceSelectors;
import org.chthonios.iam.realm.Realms;
import org.chthonios.iam.realm.key.RealmKeys;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.config.AutowireCapableBeanFactory;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLFactory;

import java.time.Instant;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Checks the same write through MockMvc and the internal queue. */
@SpringBootTest
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@ActiveProfiles("in-memory")
class IacBusTokenTest extends AbstractIacServiceTest {

    @Autowired private MockMvc mvc;
    @Autowired private ProducerTemplate producer;
    @Autowired private CamelContext camel;
    @Autowired private RealmKeys keys;
    @Autowired private Realms realms;
    @Value(AUDIENCE_IAM) private String iamAudience;
    @Value(IAC_QUEUE_URI_SDK) private String queue;
    @Value(IAC_QUEUE_URI_PRIVILEGED_FWD_IAC) private String privileged;
    @Value(CHTHONIOS_PASSPHRASE) private String passphrase;

    @Autowired
    IacBusTokenTest(ObjectMapper mapper, YAMLFactory yaml) {
        super(mapper, yaml);
    }

    private enum Case {
        VALID(200), MULTI_TARGET(403), WITH_IAM(200), EXPIRED(401), WRONG_AUDIENCE(403), OTHER_REALM(401), PAT(200), LIMITED_PAT(403),
        ANONYMOUS(401), PASSPHRASE(200), READ_ONLY(403), IAM_DOWN(503);

        final int status;
        Case(int status) { this.status = status; }
    }

    @BeforeAll
    void bindDevelopers() throws Exception {
        loadFixtures();
        int status = mvc.perform(post("/resources").header(IAM_PASSPHRASE, passphrase)
                .contentType("application/yaml").content("""
                        apiVersion: rbac.chthonios.org/v1
                        kind: Role
                        metadata: {namespace: bus-auth, name: writer}
                        spec:
                          rules: [{apiGroups: [iac.chthonios.org], resources: [Resource], verbs: [create, update]}]
                        ---
                        apiVersion: rbac.chthonios.org/v1
                        kind: RoleBinding
                        metadata: {namespace: bus-auth, name: writer}
                        spec:
                          subjects: [{kind: Group, name: DG-Developers, apiGroup: rbac.chthonios.org}]
                          roleRef: {kind: Role, name: writer, apiGroup: rbac.chthonios.org}
                        """)).andReturn().getResponse().getStatus();
        assertEquals(200, status);
    }

    @AfterEach
    void clearState() {
        ThreadLocalState.clear();
    }

    @ParameterizedTest
    @EnumSource(Case.class)
    void httpAndBusAgree(Case scenario) throws Exception {
        var headers = switch (scenario) {
            case ANONYMOUS -> Map.<String, String>of();
            case PASSPHRASE -> Map.of(IAM_PASSPHRASE, passphrase);
            case VALID -> Map.of(IAM_TOKEN, token("ben", "benspassword", iacAudience));
            case WRONG_AUDIENCE -> Map.of(IAM_TOKEN, token("ben", "benspassword", iamAudience));
            case MULTI_TARGET, WITH_IAM, OTHER_REALM, EXPIRED, READ_ONLY -> Map.of(IAM_TOKEN, signed(scenario));
            case PAT, LIMITED_PAT -> Map.of(IAM_TOKEN, pat(scenario));
            case IAM_DOWN -> Map.of(IAM_TOKEN, "pat-outage");
        };
        var destination = camel.getEndpoint(privileged);
        var forwarded = new AtomicInteger();
        var monitor = new EventNotifierSupport() {
            @Override
            public void notify(CamelEvent event) {
                if (event instanceof CamelEvent.ExchangeSendingEvent sending) {
                    if (sending.getEndpoint().equals(destination)) forwarded.incrementAndGet();
                    var message = sending.getExchange().getMessage();
                    // Make IAM unable to answer the introspection request without stopping the shared route.
                    if (scenario == Case.IAM_DOWN && "introspect".equals(message.getHeader(IAM_OPERATION))) {
                        message.setHeader(IAM_OPERATION, "unavailable");
                    }
                }
            }
        };
        camel.getManagementStrategy().addEventNotifier(monitor);
        monitor.start();
        try {
            var request = post("/resources").contentType("application/json").content(resource("http"));
            headers.forEach(request::header);
            assertEquals(scenario.status, mvc.perform(request).andReturn().getResponse().getStatus());
            Exchange reply = send(headers);
            String expected = switch (scenario.status) {
                case 401 -> scenario == Case.ANONYMOUS ? InteractiveLoginRequiredException.class.getName()
                        : InvalidCredentialException.class.getName();
                case 403 -> UnauthorisedAccessException.class.getName();
                case 503 -> ServiceUnavailableException.class.getName();
                default -> null;
            };
            assertEquals(expected, reply.getMessage().getHeader(EXCEPTION));
            assertEquals(switch (scenario) {
                case MULTI_TARGET, EXPIRED, WRONG_AUDIENCE, OTHER_REALM, IAM_DOWN -> 0;
                default -> 1;
            }, forwarded.get());
        } finally {
            camel.getManagementStrategy().removeEventNotifier(monitor);
            monitor.stop();
        }
    }

    @Test
    void onlyTheCaughtExceptionCanSignalLogin() {
        var denial = send(Map.of(EXCEPTION, "forged")).getMessage();
        String reason = denial.getHeader(EXCEPTION, String.class);
        assertEquals(InteractiveLoginRequiredException.class.getName(), reason);
        assertEquals("No credentials provided.", denial.getBody(String.class));
        assertNull(denial.getHeader(EXCEPTION_TRACE));
        var response = new MockHttpServletResponse();
        new AbstractApi() {
            @Override protected String getAudience() { return iacAudience; }
            void mapDenial() {
                setCodeForException(null, response, new RemoteException(reason, null, null, null));
            }
        }.mapDenial();
        assertEquals(401, response.getStatus());
        assertNull(response.getRedirectedUrl());

        var success = send(Map.of(EXCEPTION, reason, EXCEPTION_MESSAGE, "forged", EXCEPTION_TRACE, "forged",
                IAM_PASSPHRASE, passphrase)).getMessage();
        for (String name : List.of(EXCEPTION, EXCEPTION_MESSAGE, EXCEPTION_TRACE)) assertNull(success.getHeader(name));
        var failed = send(Map.of(EXCEPTION, reason, IAM_PASSPHRASE, "incorrect-secret")).getMessage();
        assertEquals(UnauthorisedAccessException.class.getName(), failed.getHeader(EXCEPTION));
        assertFalse(failed.getBody(String.class).contains("incorrect-secret"));
        assertFalse(failed.getHeaders().toString().contains("incorrect-secret"));
    }

    @Test
    void anExplicitEmptySecretIsNotAnInvitationToSignIn() {
        assertEquals(InvalidCredentialException.class.getName(),
                send(Map.of(IAM_PASSPHRASE, "")).getMessage().getHeader(EXCEPTION));
    }

    @Test
    void identityHeadersOnTheInternalQueueAreIgnored() throws Exception {
        var headers = new HashMap<>(Map.of(
                IAM_AUTH_DETAILS, "{\"subject\":\"ben\",\"roles\":[\"DG-Developers\"]}",
                IAM_AUTH_SUBJECT, "ben", "X-Chth-Iam-Auth-Roles", "DG-Developers",
                "X-Chth-Iam-Auth-Other", "forged"));
        assertEquals(InteractiveLoginRequiredException.class.getName(), send(headers).getMessage().getHeader(EXCEPTION));
        headers.put(IAM_TOKEN, token("space cadet", "spacecadetspassword", iacAudience));
        assertEquals(UnauthorisedAccessException.class.getName(), send(headers).getMessage().getHeader(EXCEPTION));
        headers.put(IAM_TOKEN, token("ben", "benspassword", iacAudience));
        headers.put(IAM_AUTH_DETAILS, "invalid");
        headers.put(IAM_AUTH_SUBJECT, "space cadet");
        assertNull(send(headers).getMessage().getHeader(EXCEPTION));
    }

    @Test
    void aNestedDirectRouteRestoresTheOuterCallerEvenOnFailure(@Autowired AutowireCapableBeanFactory factory) throws Exception {
        // Exercise standalone's direct transport alongside the in-memory profile's JMS routes.
        var routes = new ResourceRoutes();
        factory.autowireBean(routes);
        ReflectionTestUtils.setField(routes, "internalId", "direct-test");
        ReflectionTestUtils.setField(routes, "internalUri", "direct:bus-test");
        ReflectionTestUtils.setField(routes, "privilegedId", "direct-trusted");
        ReflectionTestUtils.setField(routes, "privilegedConsumerUri", "direct:trusted");
        ReflectionTestUtils.setField(routes, "privilegedProducerUriFwd", "direct:trusted");
        camel.addRoutes(routes);
        try {
            var outer = ThreadLocalState.headers.get();
            outer.put(IAM_AUTH_SUBJECT, "outer");
            outer.put(IAM_PASSPHRASE, "outer-value");
            var expected = new HashMap<>(outer);
            assertNull(send("direct:bus-test", Map.of(IAM_PASSPHRASE, passphrase)).getMessage().getHeader(EXCEPTION));
            assertTrue(expected.equals(ThreadLocalState.headers.get()));
            for (var headers : List.of(Map.<String, String>of(), Map.of(IAM_TOKEN, "invalid", IAM_PASSPHRASE, passphrase))) {
                var reply = send("direct:bus-test", headers);
                assertEquals(headers.isEmpty() ? InteractiveLoginRequiredException.class.getName()
                        : InvalidCredentialException.class.getName(), reply.getMessage().getHeader(EXCEPTION));
                assertTrue(expected.equals(ThreadLocalState.headers.get()));
            }
        } finally {
            for (String id : List.of("direct-test", "direct-trusted")) {
                camel.getRouteController().stopRoute(id);
                camel.removeRoute(id);
            }
        }
    }

    /** The CLI and every other bus client send expressions this way, so HTTP's check alone isn't enough. */
    @Test
    void aBusRequestCarriesNoExpressionWhenTheyAreOff(@Autowired AutowireCapableBeanFactory factory) throws Exception {
        var routes = new ResourceRoutes();
        factory.autowireBean(routes);
        ReflectionTestUtils.setField(routes, "expressions", new RequestExpressions(false));
        ReflectionTestUtils.setField(routes, "internalId", "direct-guarded");
        ReflectionTestUtils.setField(routes, "internalUri", "direct:guarded");
        ReflectionTestUtils.setField(routes, "privilegedId", "direct-guarded-trusted");
        ReflectionTestUtils.setField(routes, "privilegedConsumerUri", "direct:guarded-trusted");
        ReflectionTestUtils.setField(routes, "privilegedProducerUriFwd", "direct:guarded-trusted");
        camel.addRoutes(routes);
        try {
            var code = new ResourceSelectors(null, null, List.of("groovy(body)"), null, null);
            var filter = new ResourceSelectors(null, List.of("groovy(true)"), null, null, null);
            var table = new ResourceSelectors(null, null, List.of("ctl(get)"), null, null);
            String refused = BadRequestException.class.getName();
            assertEquals(refused, ask("transform", code));
            assertEquals(refused, ask("get", code));
            assertEquals(refused, ask("list", filter));
            var create = new CreateResourcesRequest(fromJson(resource("bus")));
            create.setSelectors(code);
            assertEquals(refused, ask("insert-or-update", create));
            assertNull(ask("list", table));
        } finally {
            for (String id : List.of("direct-guarded", "direct-guarded-trusted")) {
                camel.getRouteController().stopRoute(id);
                camel.removeRoute(id);
            }
        }
    }

    /** Asks with the passphrase, which RBAC never refuses, and returns the error's class if there is one. */
    private Object ask(String verb, Object body) {
        return producer.request("direct:guarded", request -> {
            var message = request.getMessage();
            Map.of(IAM_PASSPHRASE, passphrase, IAC_VERB, verb, IAC_DRY_RUN, "true", IAC_NAMESPACE, "default",
                    IAC_KIND, "ResourceSchema", IAC_NAME, "iac-chthonios-org-v1-Aliases").forEach(message::setHeader);
            message.setBody(objectMapper.writeValueAsString(body));
        }).getMessage().getHeader(EXCEPTION);
    }

    private Exchange send(Map<String, String> headers) {
        return send(queue, headers);
    }

    private Exchange send(String uri, Map<String, String> headers) {
        var exchange = producer.request(uri, request -> {
            var message = request.getMessage();
            headers.forEach(message::setHeader);
            message.setHeader(IAM_AUTHORIZATION, "private");
            message.setHeader("Authorization", "private");
            message.setHeader(IAM_PASSWORD, "private");
            message.setHeader(IAC_VERB, "insert-or-update");
            message.setHeader(IAC_DRY_RUN, "false");
            message.setBody(objectMapper.writeValueAsString(new CreateResourcesRequest(fromJson(resource("bus")))));
        });
        assertNull(exchange.getException());
        for (String name : List.of(IAM_TOKEN, IAM_AUTHORIZATION, "Authorization", IAM_PASSWORD, IAM_PASSPHRASE,
                IAM_AUTH_DETAILS, IAM_AUTH_SUBJECT, "X-Chth-Iam-Auth-Roles", "X-Chth-Iam-Auth-Other")) {
            assertTrue(exchange.getMessage().getHeader(name) == null, name);
        }
        assertFalse(ThreadLocalState.headers.get().containsKey(IAM_AUTH_DETAILS));
        return exchange;
    }

    private String resource(String name) {
        return """
                {"apiVersion":"iac.chthonios.org/v1","kind":"Resource",
                 "metadata":{"name":"%s","namespace":"bus-auth"},"spec":{"width":100}}
                """.formatted(name);
    }

    private String signed(Case scenario) throws Exception {
        var realm = realms.find("default").orElseThrow();
        var key = keys.signingKey(realm);
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.parse(realm.algorithm())).keyID(key.getKeyID()).build(),
                new JWTClaimsSet.Builder().subject("ben").audience(switch (scenario) {
                    case MULTI_TARGET -> List.of(iacAudience, "https://other.example.org");
                    case WITH_IAM -> List.of(iacAudience, iamAudience);
                    default -> List.of(iacAudience);
                })
                        .issuer(scenario == Case.OTHER_REALM ? realm.issuer() + "-other" : realm.issuer())
                        .expirationTime(Date.from(Instant.now().plusSeconds(scenario == Case.EXPIRED ? -60 : 60)))
                        .claim("scope", scenario == Case.READ_ONLY ? "iac:read" : "iac:write").build());
        jwt.sign(new DefaultJWSSignerFactory().createJWSSigner(key));
        return jwt.serialize();
    }

    private String pat(Case scenario) throws Exception {
        String owner = token("ben", "benspassword", iamAudience, iacAudience);
        var request = new HashMap<String, Object>();
        request.put("name", "bus-" + scenario.name());
        request.put("audience", List.of(iacAudience));
        if (scenario == Case.LIMITED_PAT) request.put("groups", List.of("DG-Editors"));
        var reply = iam.call("default", "tokens.issue", Iam.bearer(owner), request);
        assertEquals(201, reply.status());
        return reply.body().get("token").asString();
    }
}
