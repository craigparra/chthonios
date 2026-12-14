package org.chthonios;

import org.apache.camel.CamelContext;
import org.chthonios.encryption.service.EncryptionService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.io.support.PropertiesLoaderUtils;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.TestSocketUtils;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;
import java.util.stream.Stream;

import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAM;
import static org.chthonios.core.conf.Properties.AUDIENCE_IAC;
import static org.chthonios.core.conf.Properties.IAM_DIGEST_ITERATIONS;
import static org.chthonios.core.conf.Properties.IAM_DIGEST_SALT;
import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(classes = Application.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "server.address=127.0.0.1")
@ActiveProfiles(PROFILE_IN_MEMORY)
class OldPathsAreGoneTest {

    @Value("${local.server.port}")
    private int port;

    @DynamicPropertySource
    static void freePort(DynamicPropertyRegistry properties) {
        int port = TestSocketUtils.findAvailableTcpPort();
        properties.add("spring.ldap.embedded.port", () -> port);
        int http = TestSocketUtils.findAvailableTcpPort();
        properties.add("server.port", () -> http);
    }

    private RestClient client() {
        return RestClient.builder().baseUrl("http://127.0.0.1:" + port)
                .requestFactory(new JdkClientHttpRequestFactory()).build();
    }

    @ParameterizedTest
    @CsvSource({
            "GET, /iam/auth/token", "GET, /iam/auth/verify", "POST, /iam/auth/refresh",
            "GET, /iam/auth/details", "POST, /iam/auth/token/issue", "GET, /iam/auth/tokens",
            "POST, /iam/auth/token/revoke/1", "POST, /iam", "POST, /iam/exchange/iam-secure",
            "POST, /iam/exchange/iam-trusted", "POST, /exchange/policy", "POST, /exchange/policy-service",
            "POST, /policy/exchange/policy", "POST, /policy/exchange/policy-service"
    })
    void isNotFound(String method, String path) {
        client().method(HttpMethod.valueOf(method)).uri(path).accept(MediaType.APPLICATION_JSON)
                .exchange((request, response) -> {
                    assertEquals(404, response.getStatusCode().value());
                    return null;
                });
    }

    @Test
    void noRouteListensOnAnOldQueue(@Autowired CamelContext camel) {
        assertFalse(camel.getRoutes().isEmpty());
        for (var route : camel.getRoutes()) {
            String uri = route.getEndpoint().getEndpointUri();
            assertFalse(uri.contains(".POLICY.") || uri.contains(".IAM.REQ."), route::getRouteId);
        }
    }

    @Test
    void noPropertyNamesTheGateway() throws Exception {
        var resolver = new PathMatchingResourcePatternResolver();
        var resources = Stream.concat(Stream.of(resolver.getResources("classpath*:*.properties")),
                Stream.of(resolver.getResources("classpath*:config/*.properties"))).toList();
        boolean foundStandalone = false;
        for (var resource : resources) {
            foundStandalone |= "application-standalone.properties".equals(resource.getFilename());
            for (var key : PropertiesLoaderUtils.loadProperties(resource).stringPropertyNames()) {
                assertFalse(key.startsWith("chthonios.gateway.policy") || key.startsWith("chthonios.service.policy"),
                        () -> resource.getFilename() + " " + key);
            }
        }
        assertTrue(foundStandalone);
    }

    @Test
    void anOldPatStillWorksAtIac(@Autowired @Qualifier(JDBC_TEMPLATE_IAM) JdbcTemplate jdbc,
                                @Autowired EncryptionService encryption, @Value(IAM_DIGEST_SALT) String salt,
                                @Value(IAM_DIGEST_ITERATIONS) int iterations, @Value(AUDIENCE_IAC) String audience)
            throws Exception {
        String id = encodedUuid();
        String pat = "pat-" + encodedUuid();
        jdbc.update("insert into tokens (id, subject, name, digest, expires, revoked) values (?,?,?,?,?,?)",
                id, "chthonios", "old", encryption.digest(salt, iterations, null, pat),
                System.currentTimeMillis() + 60000, false);
        jdbc.update("insert into token_audience (id, url) values (?,?)", id, audience);
        jdbc.update("insert into token_roles (id, role) values (?,?)", id, "DG-SUPER");
        assertEquals(401, listNamespaces("pat-unknown"));
        assertEquals(200, listNamespaces(pat));
    }

    private static String encodedUuid() {
        return Base64.getEncoder().encodeToString(UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8));
    }

    private int listNamespaces(String pat) {
        return client().get().uri("/iac/kinds/Namespace").accept(MediaType.APPLICATION_JSON)
                .headers(headers -> headers.setBearerAuth(pat))
                .exchange((request, response) -> response.getStatusCode().value());
    }
}
