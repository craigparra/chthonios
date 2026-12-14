package org.chthonios.iam.realm.user;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class GraphGroupsTest extends ExternalFixture {
    @Test void applicationCredentialsPaginationAndIncompleteAnswers() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String root = "http://127.0.0.1:" + server.getAddress().getPort();
        String oid = "9cb63c2c-b947-48c8-9758-bf318bc69426";
        String user = "/users/" + oid;
        String groups = user + "/transitiveMemberOf/microsoft.graph.group";
        var next = new AtomicReference<>(root + groups + "?page=2");
        var count = new AtomicReference<>(2);
        var enabled = new AtomicReference<>(true);
        var form = new AtomicReference<String>();
        server.createContext("/", exchange -> {
            try (exchange) {
                var uri = exchange.getRequestURI();
                String body;
                if (uri.getPath().equals("/token")) {
                    form.set(new String(exchange.getRequestBody().readAllBytes(), UTF_8));
                    body = "{\"access_token\":\"app\"}";
                } else if (!"Bearer app".equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                    exchange.sendResponseHeaders(401, -1);
                    return;
                } else if (uri.getPath().equals(user)) {
                    body = "{\"accountEnabled\":" + enabled.get() + "}";
                } else if (!uri.getPath().equals(groups) || next.get() == null) {
                    exchange.sendResponseHeaders(503, -1);
                    return;
                } else if (count.get() == null) {
                    body = "{\"value\":[{\"id\":\"first\"}]}";
                } else if ("page=2".equals(uri.getQuery())) {
                    body = "{\"value\":[{\"id\":\"second\"}]}";
                } else {
                    body = "{\"@odata.count\":" + count.get() + ",\"value\":[{\"id\":\"first\"}],\"@odata.nextLink\":\"" + next.get() + "\"}";
                }
                exchange.sendResponseHeaders(200, body.length());
                exchange.getResponseBody().write(body.getBytes(UTF_8));
            }
        });
        server.start();
        try {
            var ids = identities("groups-from=graph", "graph.base-uri=" + root, "graph.token-uri=" + root + "/token",
                    "graph.client-id=reader", "graph.client-secret=read-secret",
                    "admission.allow-all=false", "admission.allowed-groups=first");
            var access = admission(ids, NOW);
            var userLink = ids.resolve("corp", ISSUER, "one", Map.of("oid", oid));
            var evidence = access.check(userLink);
            assertTrue(form.get().contains("grant_type=client_credentials"));
            assertTrue(form.get().contains("client_secret=read-secret"));
            assertTrue(form.get().contains("client_id=reader"));
            assertEquals(Set.of("first", "second"), access.resolve(evidence.version()).groups().get());
            enabled.set(false);
            assertThrows(ProviderAdmission.Denied.class, () -> access.recheck("corp", userLink.subject(), evidence.version()));
            enabled.set(true);
            count.set(null);
            assertThrows(SourceUnavailableException.class, () -> access.check(userLink));
            count.set(3);
            assertThrows(SourceUnavailableException.class, () -> access.recheck("corp", userLink.subject(), evidence.version()));
            count.set(2);
            for (String unsafe : new String[]{root + user, root + groups + "?page=1", root.replace("127.0.0.1","localhost") + groups, null}) {
                next.set(unsafe);
                assertThrows(SourceUnavailableException.class, () -> access.recheck("corp", userLink.subject(), evidence.version()));
            }
        } finally {
            server.stop(0);
        }
    }
}
