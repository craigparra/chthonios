package org.chthonios.http.bus;

import org.chthonios.core.model.HttpEntities;
import org.chthonios.core.model.HttpRequestContext;
import org.chthonios.http.conf.AdapterDefinition;

import java.net.URI;
import java.net.URLEncoder;
import java.util.Map;
import java.util.StringJoiner;

import static java.nio.charset.StandardCharsets.UTF_8;

/** A request that is ready to send to a backend. */
record BackendRequest(URI uri, String method, Map<String, String> headers, byte[] entity) {
    /** Builds a backend request from a caller's. Refuses unsafe methods, paths and headers. */
    static BackendRequest prepare(AdapterDefinition adapter, HttpRequestContext request) {
        String method = request.method();
        if (!BackendHeaders.token(method) || method.equalsIgnoreCase("CONNECT") || method.equalsIgnoreCase("TRACE"))
            throw new InvalidItem();

        AdapterDefinition.Target target;
        try {
            target = adapter.target(request.path());
        } catch (IllegalArgumentException invalid) {
            throw new InvalidItem();
        }
        var settings = target.settings();
        String prefix = settings.basePath().equals("/") ? "" : settings.basePath();
        URI uri = URI.create(adapter.origin() + prefix + target.path() + query(request.queryParams()));
        var headers = BackendHeaders.request(adapter, settings, request);
        try {
            byte[] entity = HttpEntities.encode(request, headers.get("Content-Type"),
                    headers.get("Content-Encoding"), adapter.limits().maxBodyBytes());
            return new BackendRequest(uri, method, headers, entity);
        } catch (HttpEntities.EncodingException invalid) {
            throw new InvalidItem(invalid.failure());
        }
    }

    private static String query(Map<String, String> params) {
        if (params == null || params.isEmpty()) return "";
        var result = new StringJoiner("&", "?", "");
        params.forEach((key, value) -> result.add(encode(key) + "=" + encode(value)));
        return result.toString();
    }

    private static String encode(String value) {
        if (value == null || !UTF_8.newEncoder().canEncode(value)) throw new InvalidItem();
        return URLEncoder.encode(value, UTF_8).replace("+", "%20").replace("*", "%2A").replace("%7E", "~");
    }

    @Override public String toString() { return "BackendRequest[redacted]"; }
}
