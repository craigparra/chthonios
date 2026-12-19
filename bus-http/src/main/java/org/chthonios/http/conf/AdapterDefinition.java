package org.chthonios.http.conf;

import org.chthonios.core.sdk.HttpAddresses.Endpoints;
import org.chthonios.http.auth.AuthenticationFactory;
import org.chthonios.http.auth.BackendAuthentication;

import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The checked configuration of one HTTP adapter. */
public final class AdapterDefinition {
    private final Endpoints endpoints;
    private final String routeId;
    private final URI origin;
    private final Settings defaults;
    private final Map<String, Settings> overrides;
    private final Set<String> reservedHeaders;
    private final Limits limits;
    private final BackendAuthentication authentication;

    AdapterDefinition(HttpProperties input, Endpoints endpoints, Map<String, AuthenticationFactory> factories) {
        this.endpoints = endpoints;
        routeId = input.routeId() == null ? name() : input.routeId();
        check(routeId.matches("[a-zA-Z0-9_.-]+"), "route ID");
        origin = origin(input.baseUrl());
        limits = new Limits(input.maxBatchSize(), input.maxConcurrency(), input.maxBodyBytes(),
                input.maxMessageBytes(), input.capacityTimeout(), input.connectTimeout(), input.responseTimeout());
        defaults = new Settings(input.basePath() == null ? "/" : input.basePath(),
                input.headers() == null ? Map.of() : input.headers());
        var reserved = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        reserved.addAll(defaults.headers().keySet());
        var variants = new HashMap<String, Settings>();
        if (input.overrides() != null) {
            for (var variant : input.overrides()) {
                String key = path(variant.path());
                check(!variant.clearHeaders() || variant.headers() == null, "clear-headers");
                var headers = variant.headers() == null ? defaults.headers() : variant.headers();
                String base = variant.basePath() == null ? defaults.basePath() : variant.basePath();
                var settings = new Settings(base, variant.clearHeaders() ? Map.of() : headers);
                check(variants.put(key, settings) == null, "duplicate override path");
                reserved.addAll(settings.headers().keySet());
            }
        }
        overrides = Map.copyOf(variants);
        reservedHeaders = Collections.unmodifiableSet(reserved);
        authentication = bindAuthentication(input.authentication(), factories);
    }

    private BackendAuthentication bindAuthentication(Map<String, String> properties,
                                                     Map<String, AuthenticationFactory> factories) {
        if (properties == null) return BackendAuthentication.NONE;
        check(!reservedHeaders.contains("Authorization"), "Authorization header conflict");
        var settings = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
        properties.forEach((key, value) ->
                check(value != null && settings.putIfAbsent(key, value) == null, "authentication setting"));
        String type = settings.remove("type");
        check(type != null && !type.isBlank(), "authentication type");
        var factory = factories.get(type);
        check(factory != null, "authentication type");
        if ("oauth2-client-credentials".equals(type)) {
            check("https".equalsIgnoreCase(origin.getScheme()), "OAuth origin");
        }
        try {
            var strategy = factory.create(Map.copyOf(settings));
            if (strategy != null) return strategy;
        } catch (RuntimeException ignored) {
            // Factory diagnostics may contain credentials.
        }
        throw new IllegalArgumentException("Invalid HTTP adapter authentication settings");
    }

    /** Returns the adapter's name. */
    public String name() { return endpoints.name(); }
    /** Returns the ID of the adapter's route. */
    public String routeId() { return routeId; }
    /** Returns the backend's scheme, host and port. */
    public URI origin() { return origin; }
    /** Returns the adapter's bus addresses. */
    public Endpoints endpoints() { return endpoints; }
    /** Returns the address of the route that runs one request. */
    public String internalUri() { return "direct:bus-http." + name() + ".execute"; }
    /** Returns the headers that callers may not set. */
    public Set<String> reservedHeaders() { return reservedHeaders; }
    /** Returns the adapter's limits. */
    public Limits limits() { return limits; }
    /** Returns how the adapter authenticates with the backend. */
    public BackendAuthentication authentication() { return authentication; }

    /** Returns the settings for a path. */
    public Settings select(String path) {
        return target(path).settings();
    }

    /** A checked path and the settings that apply to it. */
    public record Target(String path, Settings settings) {
        @Override public String toString() { return "Target[redacted]"; }
    }

    /** Checks a path and returns the settings that apply to it. */
    public Target target(String value) {
        String path = path(value);
        return new Target(path, overrides.getOrDefault(path, defaults));
    }

    // The backend HTTP writer substitutes '?' outside Latin-1. Only tab is allowed among controls.
    /** Returns whether a value is safe to send as a header. */
    public static boolean validHeaderValue(String value) {
        return value != null && value.chars().allMatch(c -> c == '\t' || c <= 0xff && !Character.isISOControl(c));
    }

    /** The base path and fixed headers of a set of requests. */
    public record Settings(String basePath, Map<String, String> headers) {
        /** Checks the base path and headers. Refuses repeated headers. */
        public Settings {
            basePath = path(basePath).replaceFirst("(?<=.)/+$", "");
            var mandatory = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
            headers.forEach((key, value) -> {
                check(key.matches("[!#$%&'*+.^_`|~A-Za-z0-9-]+") && !mandatory.containsKey(key), "header name");
                check(validHeaderValue(value) && !value.isBlank() && value.equals(value.strip())
                        && !value.contains("${"), "header value");
                mandatory.put(key, value);
            });
            headers = Collections.unmodifiableMap(mandatory);
        }

        @Override public String toString() { return "Settings[redacted]"; }
    }

    /** Limits on the size, number and duration of requests. */
    public record Limits(int maxBatchSize, int maxConcurrency, int maxBodyBytes, int maxMessageBytes,
                         Duration capacityTimeout, Duration connectTimeout, Duration responseTimeout) {
        /** Requires positive sizes and durations that fit in memory. */
        public Limits {
            for (int size : new int[]{maxBatchSize, maxConcurrency, maxBodyBytes, maxMessageBytes}) {
                check(size > 0 && size <= Integer.MAX_VALUE - 8, "size limit");
            }
            check(4L * ((maxBodyBytes + 2L) / 3) <= Integer.MAX_VALUE - 8, "encoded body size");
            for (Duration timeout : List.of(capacityTimeout, connectTimeout, responseTimeout)) {
                check(timeout.compareTo(Duration.ofMillis(1)) >= 0
                        && timeout.compareTo(Duration.ofMillis(Integer.MAX_VALUE)) <= 0, "timeout");
            }
        }
    }

    private static URI origin(String value) {
        URI uri = parse(value);
        check(("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                && uri.getHost() != null && uri.getRawUserInfo() == null && !uri.getRawAuthority().endsWith(":")
                && uri.getPort() != 0 && uri.getPort() <= 65535
                && (uri.getRawPath().isEmpty() || uri.getRawPath().equals("/")), "origin");
        return URI.create(value.endsWith("/") ? value.substring(0, value.length() - 1) : value);
    }

    private static String path(String value) {
        check(value != null && !value.isBlank() && !value.matches("[A-Za-z][A-Za-z0-9+.-]*:.*"), "path");
        String normalized = value.startsWith("/") ? value : "/" + value;
        check(!normalized.startsWith("//") && StandardCharsets.UTF_8.newEncoder().canEncode(normalized), "path");
        // Decode only a validation copy. Keep the exact escapes for matching and dispatch.
        String decoded = parse(normalized).getPath();
        for (int depth = 1; ; depth++) {
            check(!decoded.startsWith("//") && !decoded.contains("\\")
                    && decoded.chars().noneMatch(Character::isISOControl), "path");
            for (String segment : decoded.split("/")) {
                check(!segment.equals(".") && !segment.equals(".."), "path");
            }
            Matcher escapes = ESCAPE.matcher(decoded);
            if (!escapes.find()) break;
            // Bound work on recursively escaped input and fail closed.
            check(depth < 8, "path");
            decoded = escapes.replaceAll(match -> Matcher.quoteReplacement(
                    URLDecoder.decode(match.group(), StandardCharsets.UTF_8)));
        }
        // URI.toASCIIString() also applies Unicode normalization, which changes exact identifiers.
        return NON_ASCII.matcher(normalized).replaceAll(match -> URLEncoder.encode(match.group(), StandardCharsets.UTF_8));
    }

    private static final Pattern NON_ASCII = Pattern.compile("[^\\p{ASCII}]++");
    private static final Pattern ESCAPE = Pattern.compile("(?:%[0-9a-fA-F]{2})++");

    private static URI parse(String value) {
        check(value != null && !value.isBlank(), "URI");
        try {
            URI uri = new URI(value);
            check(uri.getRawQuery() == null && uri.getRawFragment() == null, "URI");
            return uri;
        } catch (URISyntaxException ignored) {
            throw new IllegalArgumentException("Invalid HTTP adapter URI");
        }
    }

    private static void check(boolean valid, String field) {
        if (!valid) throw new IllegalArgumentException("Invalid HTTP adapter " + field);
    }
}
