package org.chthonios.http;

import org.apache.camel.CamelContext;
import org.apache.camel.component.http.HttpEndpoint;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.model.HttpRequestContext;
import org.chthonios.core.sdk.HttpAdapters;
import org.chthonios.core.sdk.HttpAddresses;
import org.chthonios.http.api.HttpExchangeApi;
import org.chthonios.http.bus.BackendFixture;
import org.chthonios.http.bus.HttpAdapterRoutes;
import org.chthonios.http.conf.AdapterCatalog;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.util.TestSocketUtils;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.chthonios.http.bus.BackendFixture.json;
import static org.junit.jupiter.api.Assertions.*;

class HttpApplicationTest {
    private static final AtomicInteger BROKER_ID = new AtomicInteger(100);

    static ConfigurableApplicationContext start(String profile, BackendFixture backend, Path home,
                                                String... settings) {
        var app = new SpringApplicationBuilder(Application.class).properties(settings);
        if (backend != null) app.properties(
                "chthonios.adapter.http.adapters.one.base-url=" + backend.origin(),
                "chthonios.adapter.http.adapters.one.headers.Authorization=Bearer backend-marker");
        int port = TestSocketUtils.findAvailableTcpPort();
        return app.run("--spring.profiles.active=" + profile, "--spring.main.banner-mode=off",
                "--server.address=127.0.0.1", "--server.port=" + port,
                "--springdoc.api-docs.enabled=false", "--springdoc.swagger-ui.enabled=false",
                "--logging.level.org.apache.activemq.audit=WARN", "--camel.component.jms.receive-timeout=100",
                "--spring.artemis.mode=embedded", "--spring.artemis.embedded.persistent=false",
                "--spring.artemis.embedded.server-id=" + BROKER_ID.incrementAndGet(),
                "--spring.artemis.embedded.data-directory=" + home,
                "--chthonios.cluster.passphrase=cluster-marker", "--chthonios.service.replyto.suffix=node.1",
                "--chthonios.service.http.url=http://127.0.0.1:" + port,
                "--chthonios.adapter.http.clients.other.service-name=alternate");
    }

    @ExtendWith(OutputCaptureExtension.class)
    @Test void independentServer(@TempDir Path home, CapturedOutput output) throws Exception {
        CamelContext camel;
        try (var backend = new BackendFixture(); var context = start("http", backend, home)) {
            camel = context.getBean(CamelContext.class);
            assertEquals(1, context.getBeansOfType(HttpAdapterRoutes.class).size());
            assertEquals(1, context.getBeansOfType(HttpAdapters.class).size());
            assertEquals(1, context.getBeansOfType(HttpExchangeApi.class).size());
            assertEquals(1, context.getBean(AdapterCatalog.class).all().size());
            assertEquals(0, backend.count());
            for (String route : List.of("one - Adapter", "one - Batch", "one - HTTP"))
                assertTrue(camel.getRouteController().getRouteStatus(route).isStarted());
            var sdk = context.getBean(HttpAdapters.class);
            backend.respond(exchange -> json(exchange, 201, "null"));
            var item = new HttpRequestContext(null, null, "POST", "/test", "payload-marker");
            assertEquals(201, sdk.get("one").request(item).getBody().status());
            assertTrue(sdk.parallelRequest("one", List.of(item)).getBody().getFirst().body().isNull());
            assertEquals(2, backend.count());
            assertNull(backend.request(0).headers().getFirst("x-chth-cluster-passphrase"));
            assertEquals("Bearer backend-marker", backend.request(0).headers().getFirst("Authorization"));
            var addresses = context.getBean(HttpAddresses.class).client("one");
            for (String uri : List.of(addresses.single(), addresses.batch()))
                assertEquals(180_000, camel.getEndpoint(uri, HttpEndpoint.class).getResponseTimeout());
        } finally {
            ThreadLocalState.clear();
        }
        assertTrue(camel.isStopped());
        for (String marker : List.of("backend-marker", "cluster-marker", "payload-marker"))
            assertFalse(output.getAll().contains(marker));
    }

    @Test void clientOverridesDoNotCreateConsumers(@TempDir Path home) {
        try (var context = start("http", null, home,
                "chthonios.adapter.http.clients.other.sdk-uri=http://127.0.0.1/exchange?responseTimeout=22000",
                "chthonios.adapter.http.clients.other.batch-sdk-uri=http://127.0.0.1/exchange?responseTimeout=91000")) {
            assertTrue(context.getBean(AdapterCatalog.class).all().isEmpty());
            assertTrue(context.getBeansOfType(HttpExchangeApi.class).isEmpty());
            var endpoints = context.getBean(HttpAddresses.class).client("other");
            assertEquals("alternate", endpoints.service());
            var camel = context.getBean(CamelContext.class);
            assertNull(camel.getRoute("other - Adapter"));
            assertEquals(22_000, camel.getEndpoint(endpoints.single(), HttpEndpoint.class).getResponseTimeout());
            assertEquals(91_000, camel.getEndpoint(endpoints.batch(), HttpEndpoint.class).getResponseTimeout());
        }
    }
}
