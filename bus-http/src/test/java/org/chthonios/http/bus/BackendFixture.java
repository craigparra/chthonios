package org.chthonios.http.bus;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Loopback backend with request capture before the response handler runs. */
public final class BackendFixture implements AutoCloseable {
    public record Request(String method, URI uri, Headers headers, byte[] body) {
        @Override public String toString() { return "Request[redacted]"; }
    }

    @FunctionalInterface
    public interface Handler {
        void handle(HttpExchange exchange) throws IOException, InterruptedException;
    }

    public static final class Gate {
        private final CountDownLatch arrived = new CountDownLatch(1);
        private final CountDownLatch released = new CountDownLatch(1);

        public void hold() throws InterruptedException {
            arrived.countDown();
            if (!released.await(10, TimeUnit.SECONDS)) throw new AssertionError("Gate not released");
        }

        public boolean entered() throws InterruptedException { return arrived.await(5, TimeUnit.SECONDS); }
        public void release() { released.countDown(); }
    }

    private final HttpServer server;
    private final java.util.concurrent.ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private final List<Request> requests = new CopyOnWriteArrayList<>();
    private volatile Handler handler = exchange -> json(exchange, 200, "{}");

    public BackendFixture() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(workers);
        server.createContext("/", exchange -> {
            try (exchange) {
                requests.add(new Request(exchange.getRequestMethod(), exchange.getRequestURI(),
                        exchange.getRequestHeaders(), exchange.getRequestBody().readAllBytes()));
                handler.handle(exchange);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
    }

    public String origin() { return "http://127.0.0.1:" + server.getAddress().getPort(); }
    public int count() { return requests.size(); }
    public Request request(int index) { return requests.get(index); }
    public void respond(Handler handler) { this.handler = handler; }

    public static void json(HttpExchange exchange, int status, String body) throws IOException {
        reply(exchange, status, "application/json", body.getBytes(UTF_8));
    }

    public static void reply(HttpExchange exchange, int status, String type, byte[] body) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", type);
        exchange.sendResponseHeaders(status, body.length);
        exchange.getResponseBody().write(body);
    }

    @Override public void close() {
        server.stop(0);
        workers.shutdownNow();
        workers.close();
    }
}
