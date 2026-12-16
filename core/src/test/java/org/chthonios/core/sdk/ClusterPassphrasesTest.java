package org.chthonios.core.sdk;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.classic.methods.HttpPost;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.chthonios.core.bus.Headers.CLUSTER_PASSPHRASE;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Exercises the cluster HTTP client against a local server to verify key selection and redirect
 * handling.
 */
class ClusterPassphrasesTest {
    @Test
    void onlyExactPeers() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        var received = new AtomicReference<Headers>();
        server.createContext("/", exchange -> {
            try (exchange) {
                received.set(exchange.getRequestHeaders());
                exchange.sendResponseHeaders(204, -1);
            }
        });
        server.start();
        try {
            var environment = new MockEnvironment().withProperty("chthonios.cluster.passphrase", "active,previous")
                    .withProperty("chthonios.service.http.url", base)
                    .withProperty("chthonios.adapter.http.clients.one.sdk-uri", base + "/peer?httpMethod=POST")
                    .withProperty("chthonios.adapter.http.clients.one.batch-sdk-uri", base + "/batch");
            environment.setActiveProfiles("http");
            var builder = HttpClients.custom();
            new ClusterPassphrases(environment).configureHttpClient(builder);
            try (var client = builder.build()) {
                for (String path : List.of("/http/exchange/http", "/peer", "/batch")) {
                    client.execute(new HttpPost(base + path), response -> response.getCode());
                    assertEquals(List.of("active"), received.get().get(CLUSTER_PASSPHRASE), path);
                }
                for (String path : List.of("/peer/other", "/peer?query=value", "/other")) {
                    var post = new HttpPost(base + path);
                    post.setHeader(CLUSTER_PASSPHRASE, "caller-supplied");
                    client.execute(post, response -> response.getCode());
                    var siblingHeaders = received.get();
                    assertNull(siblingHeaders.get(CLUSTER_PASSPHRASE));
                }
                client.execute(new HttpGet(base + "/peer"), response -> response.getCode());
                assertNull(received.get().get(CLUSTER_PASSPHRASE));
            }

            var standalone = new MockEnvironment().withProperty("chthonios.cluster.passphrase", "active")
                    .withProperty("chthonios.service.http.url", base);
            standalone.setActiveProfiles("standalone");
            var direct = HttpClients.custom();
            new ClusterPassphrases(standalone).configureHttpClient(direct);
            try (var client = direct.build()) {
                client.execute(new HttpPost(base + "/http/exchange/http"), response -> response.getCode());
                assertNull(received.get().get(CLUSTER_PASSPHRASE));
            }
        } finally {
            server.stop(0);
        }
    }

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
