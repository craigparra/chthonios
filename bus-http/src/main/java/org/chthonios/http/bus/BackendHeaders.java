package org.chthonios.http.bus;

import org.chthonios.core.model.HttpRequestContext;
import org.chthonios.http.conf.AdapterDefinition;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

/** Decides which headers pass between callers and backends. */
final class BackendHeaders {
    private static final Pattern TOKEN = Pattern.compile("[!#$%&'*+.^_`|~A-Za-z0-9-]+");
    private static final Set<String> PROTECTED = Set.of(
            "authorization", "proxy-authorization", "www-authenticate", "proxy-authenticate",
            "authentication-info", "proxy-authentication-info", "private-token", "x-api-key",
            "cookie", "cookie2", "set-cookie", "set-cookie2",
            "host", "connection", "proxy-connection", "keep-alive", "upgrade", "te", "trailer",
            "transfer-encoding", "content-length", "expect", "forwarded", "via", "x-real-ip",
            "x-original-url", "x-rewrite-url", "x-http-method-override");

    private BackendHeaders() {}

    /** Returns whether a value is a valid HTTP token. */
    static boolean token(String value) {
        return value != null && TOKEN.matcher(value).matches();
    }

    private static boolean protectedField(AdapterDefinition adapter, String name) {
        String key = name.toLowerCase(Locale.ROOT);
        return adapter.reservedHeaders().contains(name) || PROTECTED.contains(key)
                || key.startsWith("camel") || key.startsWith("x-camel-") || key.startsWith("x-chth-")
                || key.startsWith("x-chthonios-") || key.startsWith("x-forwarded-");
    }

    /** Returns the headers to send. Refuses repeated, invalid and protected ones. */
    static Map<String, String> request(AdapterDefinition adapter, AdapterDefinition.Settings settings,
                                       HttpRequestContext request) {
        var result = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
        if (request.headers() != null) {
            request.headers().forEach((name, value) -> {
                if (!token(name) || !AdapterDefinition.validHeaderValue(value)
                        || (!name.equalsIgnoreCase("Content-Type") && protectedField(adapter, name))
                        || result.putIfAbsent(name, value) != null) throw new InvalidItem();
            });
        }
        String type = request.contentType();
        String supplied = result.remove("Content-Type");
        if (type == null) type = supplied;
        if (type != null) {
            if (type.isBlank() || !AdapterDefinition.validHeaderValue(type) || (supplied != null && !type.equals(supplied)))
                throw new InvalidItem();
            if (adapter.reservedHeaders().contains("Content-Type")) {
                if (!type.equals(settings.headers().get("Content-Type"))) throw new InvalidItem();
            } else {
                result.put("Content-Type", type);
            }
        }
        result.putAll(settings.headers());
        return Collections.unmodifiableMap(result);
    }

    /** Returns the backend headers that a caller may see. */
    static Map<String, List<String>> response(AdapterDefinition adapter, Map<String, List<String>> fields) {
        var nominees = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        fields.forEach((name, values) -> {
            if ("Connection".equalsIgnoreCase(name)) {
                for (String value : values) {
                    for (String field : value.split(",")) nominees.add(field.trim());
                }
            }
        });
        var result = new LinkedHashMap<String, List<String>>();
        fields.forEach((name, values) -> {
            // The decoder needs response coding even when a variant owns the request field.
            if (token(name) && !name.equalsIgnoreCase("Content-Type") && !nominees.contains(name)
                    && (name.equalsIgnoreCase("Content-Encoding") || !protectedField(adapter, name))
                    && values.stream().allMatch(AdapterDefinition::validHeaderValue)) {
                result.put(name, List.copyOf(values));
            }
        });
        return Collections.unmodifiableMap(result);
    }
}
