package org.chthonios.deployment;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins every path that the bundles serve, so that a new controller can't become public unseen.
 *
 * <p>After an intended change, read {@code target/mapped-paths.txt}, then copy it over the recorded file.</p>
 */
@SpringBootTest(classes = Application.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("standalone")
class MappedPathsTest {

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping mappings;

    @Value("${local.server.port}")
    private int port;

    @Test
    void servesOnlyTheRecordedPaths() throws Exception {
        var paths = new TreeSet<String>();
        mappings.getHandlerMethods().keySet().forEach(mapping -> mapping.getPatternValues().forEach(path -> {
            var methods = mapping.getMethodsCondition().getMethods();
            if (methods.isEmpty()) paths.add("ANY " + path);
            methods.forEach(method -> paths.add(method + " " + path));
        }));
        var actual = String.join("\n", paths) + "\n";
        Files.writeString(Path.of("target/mapped-paths.txt"), actual);

        for (var path : paths) {
            assertTrue(path.matches("[A-Z]+ (/iac/.*|/iam/realms/.*|/error)"), path);
        }
        assertEquals(Files.readString(Path.of("src/test/resources/mapped-paths.txt")), actual);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/cache/get/a/b", "/datastore/x", "/encryption/x", "/versions", "/exchange/health",
            "/iam/exchange/realms", "/v3/api-docs", "/swagger-ui/index.html", "/actuator/health"})
    void internalPathsAreNotFound(String path) throws Exception {
        assertEquals(404, status(path));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/iac/kinds/Namespace", "/iam/realms/default/.well-known/openid-configuration"})
    void iacAndIamAnswer(String path) throws Exception {
        assertEquals(200, status(path));
    }

    private int status(String path) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Accept", "application/json").build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
    }
}
