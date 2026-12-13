package org.chthonios;

import org.chthonios.core.sdk.Realms;
import org.chthonios.core.sdk.Realms.Reply;
import org.chthonios.policy.service.JwtValidationService;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.TestSocketUtils;
import org.springframework.web.client.RestClient;

import java.util.Map;

import static org.chthonios.core.bus.Headers.CLUSTER_PASSPHRASE;
import static org.chthonios.core.bus.Headers.IAM_OPERATION;
import static org.chthonios.core.bus.Headers.IAM_STATUS;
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

    // It would fetch another provider's settings from the internet when the application starts.
    @MockitoBean
    private JwtValidationService externalTokens;
    @Autowired
    private Realms realms;
    @Value(IAM_QUEUE_URI_REALMS)
    private String queue;
    @Value("${local.server.port}")
    private int port;

    @DynamicPropertySource
    static void freePort(DynamicPropertyRegistry properties) {
        int port = TestSocketUtils.findAvailableTcpPort();
        properties.add("spring.ldap.embedded.port", () -> port);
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
        assertTrue(body.contains("\"issuer\":\"http://localhost:8080/iam/realms/default\""), body);
    }
}
