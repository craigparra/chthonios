package org.chthonios.http.bus;

import org.chthonios.core.model.HttpRequestContext;
import org.chthonios.core.sdk.HttpAddresses;
import org.chthonios.http.conf.AdapterCatalog;
import org.chthonios.http.conf.AdapterDefinition;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.util.List;
import java.util.Map;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class BackendRequestTest {
    private static final String PREFIX = "chthonios.adapter.http.adapters.";
    private final MockEnvironment env = new MockEnvironment()
            .withProperty(PREFIX + "gitlab.base-url", "https://gitlab.example.org/")
            .withProperty(PREFIX + "gitlab.base-path", "/api/v4/")
            .withProperty(PREFIX + "gitlab.headers.PRIVATE-TOKEN", "secret")
            .withProperty(PREFIX + "gitlab.headers.X-Private-Identity", "identity")
            .withProperty(PREFIX + "gitlab.overrides[0].path", "/graphql")
            .withProperty(PREFIX + "gitlab.overrides[0].base-path", "/api")
            .withProperty(PREFIX + "gitlab.overrides[0].headers.Authorization", "Bearer secret")
            .withProperty(PREFIX + "other.base-url", "https://gitlab.example.org")
            .withProperty(PREFIX + "other.headers.PRIVATE-TOKEN", "separate")
            .withProperty(PREFIX + "other.headers.Content-Type", "text/plain")
            .withProperty(PREFIX + "other.max-body-bytes", "5");
    private final AdapterCatalog catalog = new AdapterCatalog(env, new HttpAddresses(env));
    private final AdapterDefinition gitlab = catalog.require("gitlab");

    private BackendRequest prepare(String path) {
        return BackendRequest.prepare(gitlab, new HttpRequestContext(null, Map.of("q", "a b+&é"), null, path, null));
    }

    private BackendRequest graphql(String name, String value) {
        return BackendRequest.prepare(gitlab, new HttpRequestContext(Map.of(name, value), null, "PATCH", "graphql", "payload"));
    }

    @Test void preserveEscapes() {
        var prepared = prepare("projects/a%2Fb/files/x%2Fy");
        assertEquals("/api/v4/projects/a%2Fb/files/x%2Fy", prepared.uri().getRawPath());
        assertEquals("q=a%20b%2B%26%C3%A9", prepared.uri().getRawQuery());
        assertEquals("GET", prepared.method());
        assertNull(prepared.entity());
        var encoded = BackendRequest.prepare(gitlab, new HttpRequestContext(null, Map.of("&+", "%2F"), null, "/a%25", null));
        assertEquals("https://gitlab.example.org/api/v4/a%25?%26%2B=%252F", encoded.uri().toString());
    }

    @Test void preserveNestedUnicode() {
        String path = "/files/%25E2%2582%25AC";
        assertEquals("/api/v4" + path, prepare(path).uri().getRawPath());
        assertThrows(InvalidItem.class, () -> prepare(path + "/%252e%252e%252fsecret"));
    }

    @Test void reserveCustomHeaderAcrossVariants() {
        assertEquals("identity", prepare("/files").headers().get("X-Private-Identity"));
        assertFalse(prepare("/graphql").headers().containsKey("X-Private-Identity"));
        assertThrows(InvalidItem.class, () -> graphql("x-private-IDENTITY", "caller"));
        assertTrue(BackendHeaders.response(gitlab, Map.of("X-PRIVATE-identity", List.of("secret"))).isEmpty());
    }

    @Test void containPaths() {
        assertThrows(InvalidItem.class, () -> prepare("/a/%2e%2e%2fsecret"));
        assertThrows(InvalidItem.class, () -> prepare(null));
        for (String path : List.of("", "//host", "https://host", "file:a", "/%2fhost", "a\\b", "a%5Cb",
                "/a?b", "/a#b", "/%", "/%xz", "/..", "a/./b", "/a%2f..%2Fb", "/%252e%252E%252fsecret",
                "/%25%32%65./secret", "/a%255cb", "/a%00")) {
            var error = assertThrows(InvalidItem.class, () -> prepare(path), path);
            assertNull(error.getCause());
            assertFalse(error.failure().message().contains("secret"));
        }
        env.setProperty(PREFIX + "gitlab.base-path", "/%252e%252e");
        assertThrows(IllegalArgumentException.class, () -> new AdapterCatalog(env, new HttpAddresses(env)));
    }

    @Test void reserveVariantHeaders() {
        assertThrows(InvalidItem.class, () -> graphql("private-token","caller"));
        for (String key : List.of("AUTHORIZATION", "Cookie", "HOST", "Transfer-Encoding", "Content-Length",
                "coNNection", "TE", "Trailer", "Proxy-Authorization", "Forwarded", "X-Forwarded-Host",
                "CamelHttpUri", "X-Chth-Cluster-Passphrase", "x-chth-service", "invalid name", "X:Bad")) {
            assertThrows(InvalidItem.class, () -> graphql(key, "caller"), key);
        }
        assertThrows(InvalidItem.class, () -> graphql("X-Key", "a\r\nb"));
        assertThrows(InvalidItem.class, () -> BackendRequest.prepare(gitlab,
                new HttpRequestContext(Map.of("X-Key", "1", "x-key", "1"), null, null, "/", null)));
        assertThrows(InvalidItem.class, () -> BackendRequest.prepare(gitlab,
                new HttpRequestContext(null, null, "GET /", "/", null)));
        var item = graphql("Accept", "text/plain");
        assertEquals("/api/graphql", item.uri().getRawPath());
        assertEquals(Map.of("Accept", "text/plain", "Authorization", "Bearer secret"), item.headers());
        assertEquals("PATCH", item.method());
        assertArrayEquals("payload".getBytes(UTF_8), item.entity());
        assertEquals("BackendRequest[redacted]", item.toString());
    }

    @Test void sameHostDistinctIdentity() {
        var other = catalog.require("other");
        var request = new HttpRequestContext(Map.of("content-type", "text/plain"), null, "POST", "/a",
                "text/plain", null, null, null).withText("hello");
        var item = BackendRequest.prepare(other, request);
        assertEquals("/a", item.uri().getRawPath());
        assertEquals(2, item.headers().size());
        assertEquals("separate", item.headers().get("PRIVATE-TOKEN"));
        assertEquals("secret", BackendRequest.prepare(gitlab, request).headers().get("PRIVATE-TOKEN"));
        assertThrows(InvalidItem.class, () -> BackendRequest.prepare(other,
                new HttpRequestContext(null, null, null, "/", "text/html", null, null, null)));
        assertThrows(InvalidItem.class, () -> BackendRequest.prepare(gitlab,
                new HttpRequestContext(request.headers(), null, null, "/", "text/html", null, null, null)));
        assertEquals("SIZE", assertThrows(InvalidItem.class,
                () -> BackendRequest.prepare(other, request.withText("sixsix"))).failure().code());
    }

    @Test void cleanReply() {
        var safeHeaders = BackendHeaders.response(gitlab, Map.of(
                "Link", List.of("one","two"), "Set-Cookie", List.of("secret"), "PRIVATE-token", List.of("secret"),
                "Connection", List.of("Keep-Alive, X-Sensitive"), "x-sensitive", List.of("secret"),
                "Content-Length", List.of("5"), "Content-Type", List.of("text/plain"),
                "CamelHttpPath", List.of("secret"), "X-Chth-Cluster-Passphrase", List.of("secret"),
                "ETag", List.of("version")));
        assertEquals(List.of("one","two"), safeHeaders.get("Link"));
        assertFalse(safeHeaders.containsKey("Set-Cookie"));
        assertEquals(Map.of("Link", List.of("one", "two"), "ETag", List.of("version")), safeHeaders);
    }
}
