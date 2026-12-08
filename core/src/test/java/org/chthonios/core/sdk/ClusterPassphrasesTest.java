package org.chthonios.core.sdk;

import com.sun.net.httpserver.HttpServer;
import org.apache.hc.client5.http.classic.methods.HttpPost;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.chthonios.core.bus.Headers.CLUSTER_PASSPHRASE;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Exercises the cluster HTTP client against a local server to verify key selection and redirect
 * handling.
 */
class ClusterPassphrasesTest {

    /**
     * Checks that the HTTP client replaces a supplied credential at the cluster target and sends no
     * key to the redirect destination.
     *
     * @throws Exception if the local HTTP exchange fails
     */
    @Test
    void sendsOnlyTheActiveKeyToTheConfiguredTarget() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        var sent = new AtomicReference<String>();
        var otherCalls = new AtomicInteger();
        var otherHeader = new AtomicReference<String>();
        server.createContext("/cluster", exchange -> {
            try (exchange) {
                sent.set(exchange.getRequestHeaders().getFirst(CLUSTER_PASSPHRASE));
                exchange.getResponseHeaders().set("Location", base + "/other");
                exchange.sendResponseHeaders(307, -1);
            }
        });
        server.createContext("/other", exchange -> {
            try (exchange) {
                otherCalls.incrementAndGet();
                otherHeader.set(exchange.getRequestHeaders().getFirst(CLUSTER_PASSPHRASE));
                exchange.sendResponseHeaders(204, -1);
            }
        });
        server.start();
        try {
            var environment = new MockEnvironment().withProperty("chthonios.cluster.passphrase", "active,previous")
                    .withProperty("chthonios.service.encryption.queue.uri.sdk", base + "/cluster?httpMethod=POST");
            var keys = new ClusterPassphrases(environment);
            var builder = HttpClients.custom();
            keys.configureHttpClient(builder);
            try (var client = builder.build()) {
                var cluster = new HttpPost(base + "/cluster");
                cluster.setHeader(CLUSTER_PASSPHRASE, "caller-supplied");
                int status = client.execute(cluster, response -> response.getCode());
                assertEquals(307, status);
                assertEquals("active", sent.get());
                assertEquals(0, otherCalls.get());

                var other = new HttpPost(base + "/other");
                other.setHeader(CLUSTER_PASSPHRASE, "caller-supplied");
                int otherStatus = client.execute(other, response -> response.getCode());
                assertEquals(204, otherStatus);
                assertNull(otherHeader.get());
            }
        } finally {
            server.stop(0);
        }
    }
}
