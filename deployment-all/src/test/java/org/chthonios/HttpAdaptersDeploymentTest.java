package org.chthonios;

import com.sun.net.httpserver.HttpServer;
import org.apache.camel.CamelContext;
import org.apache.camel.Route;
import org.chthonios.core.model.HttpRequestContext;
import org.chthonios.core.sdk.HttpAdapters;
import org.chthonios.http.bus.HttpAdapterRoutes;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.TestSocketUtils;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.junit.jupiter.api.Assertions.assertEquals;

@Tag("system")
@SpringBootTest(classes = Application.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"server.address=127.0.0.1", "chthonios.passphrase=test-only"})
@ActiveProfiles(PROFILE_IN_MEMORY)
@DirtiesContext
class HttpAdaptersDeploymentTest {
    private static HttpServer backend;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry properties) throws IOException {
        backend = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        backend.createContext("/", exchange -> {
            try (exchange) {
                int status = switch (exchange.getRequestURI().getPath()) {
                    case "/one/test" -> 204;
                    case "/two/test" -> 409;
                    default -> 404;
                };
                exchange.sendResponseHeaders(status, -1);
            }
        });
        backend.start();
        for (String name : List.of("one", "two")) {
            String prefix = "chthonios.adapter.http.adapters." + name + ".";
            properties.add(prefix + "base-url", () -> "http://127.0.0.1:" + backend.getAddress().getPort());
            properties.add(prefix + "base-path", () -> "/" + name);
        }
        int http = TestSocketUtils.findAvailableTcpPort();
        properties.add("server.port", () -> http);
        int ldap = TestSocketUtils.findAvailableTcpPort();
        properties.add("spring.ldap.embedded.port", () -> ldap);
        for (String service : List.of("iam", "iac", "datastore")) {
            properties.add("chthonios.service." + service + ".db.jdbc-url", () ->
                    "jdbc:h2:mem:http-" + service + ";INIT=CREATE SCHEMA IF NOT EXISTS " + service
                            + "\\;SET SCHEMA " + service);
        }
    }

    @AfterAll static void stop() {
        if (backend != null) backend.stop(0);
    }

    @Test void twoAdaptersSameBundle(@Autowired ApplicationContext context,
                                     @Autowired CamelContext camel, @Autowired HttpAdapters sdk) throws Exception {
        assertEquals(1, context.getBeansOfType(HttpAdapters.class).size());
        assertEquals(1, context.getBeansOfType(HttpAdapterRoutes.class).size());
        var twoAdapterRoutes = camel.getRoutes().stream().map(Route::getRouteId)
                .filter(id -> id.startsWith("one - ") || id.startsWith("two - ")).collect(Collectors.toSet());
        assertEquals(6, twoAdapterRoutes.size());
        assertEquals(Set.of("one - Adapter", "one - HTTP", "one - Batch",
                "two - Adapter", "two - HTTP", "two - Batch"), twoAdapterRoutes);
        var item = new HttpRequestContext(null, null, "GET", "/test", null);
        assertEquals(204, sdk.request("one", item).getBody().status());
        assertEquals(409, sdk.get("two").parallelRequest(List.of(item)).getBody().getFirst().status());
    }
}
