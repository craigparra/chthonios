package org.chthonios.core.model;

import org.chthonios.core.bus.AbstractHttpProcessor;
import org.chthonios.core.sdk.AbstractHttpClient;

import java.util.Map;
import java.util.stream.Collectors;

/**
 * This class provides proxy HTTP request details for remote web services fronted by an {@link AbstractHttpProcessor}
 * and accessed via an {@link AbstractHttpClient} subclass.
 *
 * @param headers     the HTTP request headers
 * @param queryParams the URL query parameters
 * @param method      the HTTP method (e.g. {@code "GET"}, {@code "POST"})
 * @param path        the request path (relative to the service base URL)
 * @param body        the request body, or {@code null} for methods with no body
 * @since 1.0.0
 */
public record HttpRequestContext(
        Map<String, String> headers,
        Map<String, String> queryParams,
        String method,
        String path,
        String body
) {

    /**
     * Returns the query parameters as a URL-encoded query string.
     *
     * @return a query string of the form {@code "key1=value1&key2=value2"}, or an empty string
     *         if there are no query parameters
     */
    public String paramString() {
        return queryParams.entrySet().stream()
                .map(entry -> String.format("%s=%s", entry.getKey(), entry.getValue()))
                .collect(Collectors.joining("&"));
    }
}
