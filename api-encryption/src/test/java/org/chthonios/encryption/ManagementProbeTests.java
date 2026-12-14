package org.chthonios.encryption;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.chthonios.core.sdk.Health;
import org.chthonios.core.sdk.Ready;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.availability.AvailabilityChangeEvent;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.context.ConfigurableApplicationContext;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class ManagementProbeTests {

    private final HttpClient http = HttpClient.newHttpClient();

    private ConfigurableApplicationContext start(String profiles, String healthUri) {
        return SpringApplication.run(Application.class,
                "--spring.profiles.active=" + profiles, "--server.port=0", "--management.server.port=0",
                "--chthonios.cluster.passphrase=test-key", "--chthonios.service.health.queue.uri.sdk=" + healthUri);
    }

    private HttpResponse<String> get(int port, String path) throws Exception {
        var uri = URI.create("http://localhost:" + port + path);
        return http.send(HttpRequest.newBuilder(uri).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void soloProbesUseLocalStateAndStayOnManagementPort() throws Exception {
        try (var app = start("http", "http://localhost:${local.server.port:0}/exchange/health?${chthonios.cluster.http.options}")) {
            assertFalse(app.containsBean("springSecurityFilterChain"));
            var env = app.getEnvironment();
            int main = env.getRequiredProperty("local.server.port", Integer.class);
            int management = env.getRequiredProperty("local.management.port", Integer.class);
            assertNotEquals(main, management);
            String startup = "/actuator/health/startup";
            String readiness = "/actuator/health/readiness";
            String liveness = "/actuator/health/liveness";
            for (String path : new String[]{startup, readiness, liveness, "/startupz", "/livez", "/readyz"}) {
                assertEquals(404, get(main, path).statusCode(), path);
            }
            assertEquals(404, get(management, "/actuator/health/transport").statusCode());
            assertEquals(200, get(management, startup).statusCode());
            assertEquals(200, get(management, readiness).statusCode());
            var ready = app.getBean(Ready.class);
            ready.setReady(false);
            assertEquals(503, get(management, startup).statusCode());
            assertEquals(503, get(management, readiness).statusCode());
            assertEquals(200, get(management, liveness).statusCode());
            ready.setReady(true);
            AvailabilityChangeEvent.publish(app, ReadinessState.REFUSING_TRAFFIC);
            assertEquals(503, get(management, startup).statusCode());
            assertEquals(503, get(management, readiness).statusCode());

            var peerUri = URI.create("http://localhost:" + main + "/exchange/health");
            var anonymous = HttpRequest.newBuilder(peerUri).POST(HttpRequest.BodyPublishers.noBody()).build();
            assertEquals(401, http.send(anonymous, HttpResponse.BodyHandlers.discarding()).statusCode());

            // Resolve the SDK destination after the random application port has been assigned.
            var health = app.getAutowireCapableBeanFactory().createBean(Health.class);
            assertEquals("Ok", health.health().getBody());
        }
    }

    @Test
    void unavailableTransportOnlyFailsTheDiagnostic() throws Exception {
        try (var app = start("http,health-transport", "http://127.0.0.1:0/exchange/health")) {
            int port = app.getEnvironment().getRequiredProperty("local.management.port", Integer.class);
            assertEquals(503, get(port, "/actuator/health/transport").statusCode());
            assertEquals(200, get(port, "/actuator/health/startup").statusCode());
            assertEquals(200, get(port, "/actuator/health/readiness").statusCode());
            assertEquals(200, get(port, "/actuator/health/liveness").statusCode());
        }
    }

    @Test
    void optionalProfilesExposeLegacyRoutesAndTransportDiagnostic() throws Exception {
        try (var app = start("http,health-api,health-transport", "${chthonios.service.health.queue.uri}")) {
            var env = app.getEnvironment();
            int main = env.getRequiredProperty("local.server.port", Integer.class);
            int management = env.getRequiredProperty("local.management.port", Integer.class);
            for (String path : new String[]{"/startupz", "/readyz", "/livez"}) {
                assertEquals(200, get(main, path).statusCode(), path);
            }
            assertEquals(200, get(management, "/actuator/health/transport").statusCode());
            assertEquals(404, get(main, "/actuator/health/transport").statusCode());
        }
    }
}
