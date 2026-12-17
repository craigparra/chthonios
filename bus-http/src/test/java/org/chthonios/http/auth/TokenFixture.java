package org.chthonios.http.auth;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Local endpoint and private trust anchor. Neither the JVM defaults nor the user's stores change. */
public final class TokenFixture implements AutoCloseable {
    public final AtomicInteger requests = new AtomicInteger();
    private final HttpsServer server;
    private final SSLContext context;
    private volatile HttpHandler handler;

    public TokenFixture(Path directory) throws Exception {
        var store = directory.resolve("tokens.p12");
        var keytool = Path.of(System.getProperty("java.home"), "bin", "keytool");
        var process = new ProcessBuilder(keytool.toString(), "-genkeypair", "-alias", "tokens", "-keyalg", "EC",
                "-dname", "CN=loopback", "-ext", "SAN=ip:127.0.0.1", "-keystore", store.toString(),
                "-storetype", "PKCS12", "-storepass", "fixture").start();
        if (!process.waitFor(15, TimeUnit.SECONDS) || process.exitValue() != 0) {
            process.destroyForcibly();
            throw new IOException("Could not create loopback certificate");
        }
        var keys = KeyStore.getInstance(store.toFile(), "fixture".toCharArray());
        Files.delete(store);
        var managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        managers.init(keys, "fixture".toCharArray());
        var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(keys);
        context = SSLContext.getInstance("TLS");
        context.init(null, trust.getTrustManagers(), null);
        var tls = SSLContext.getInstance("TLS");
        tls.init(managers.getKeyManagers(), null, null);
        server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(tls));
        server.setExecutor(Thread::startVirtualThread);
        server.createContext("/token", exchange -> {
            try (exchange) {
                requests.incrementAndGet();
                handler.handle(exchange);
            }
        });
        server.start();
    }

    public ClientCredentialsFactory factory(LongSupplier ticker) {
        return new ClientCredentialsFactory(context, ticker);
    }

    public SSLContext context() { return context; }
    public String url() { return "https://127.0.0.1:" + server.getAddress().getPort() + "/token"; }
    public void respond(HttpHandler handler) { this.handler = handler; }

    public static void reply(HttpExchange exchange, int status, String json) throws IOException {
        var bytes = json.getBytes(UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    @Override public void close() { server.stop(0); }
}
