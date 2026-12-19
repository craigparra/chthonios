package org.chthonios.core.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.annotation.JsonDeserialize;
import tools.jackson.databind.node.StringNode;

import java.util.Base64;
import java.util.Map;
import java.util.stream.Collectors;

/** Canonical request for an HTTP adapter. Paths and headers may contain secrets. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record HttpRequestContext(
        Map<String, String> headers,
        Map<String, String> queryParams,
        String method,
        String path,
        String contentType,
        HttpEncoding encoding,
        HttpEncoding responseEncoding,
        @JsonDeserialize(using = HttpContextJson.class) JsonNode body
) {
    /** Copies the request and uses GET when no method is given. */
    public HttpRequestContext {
        headers = HttpContextJson.snapshot(headers);
        queryParams = HttpContextJson.snapshot(queryParams);
        method = method == null ? "GET" : method;
        body = HttpContextJson.snapshot(body, encoding);
    }

    /** Retains the original caller's already serialised text. */
    public HttpRequestContext(Map<String, String> headers, Map<String, String> queryParams,
                              String method, String path, String text) {
        this(headers, queryParams, method, path, null, text == null ? null : HttpEncoding.TEXT,
                null, text == null ? null : StringNode.valueOf(text));
    }

    @Override public JsonNode body() {
        return body == null ? null : body.deepCopy();
    }

    /** Returns a copy with a JSON body. */
    public HttpRequestContext withJson(JsonNode value) {
        return withBody(HttpEncoding.JSON, value);
    }

    /** Returns a copy with a text body. */
    public HttpRequestContext withText(String value) {
        return withBody(HttpEncoding.TEXT, value == null ? null : StringNode.valueOf(value));
    }

    /** Returns a copy with a binary body. */
    public HttpRequestContext withBytes(byte[] value) {
        return withBody(HttpEncoding.BASE64, value == null ? null :
                StringNode.valueOf(Base64.getEncoder().encodeToString(value)));
    }

    private HttpRequestContext withBody(HttpEncoding representation, JsonNode value) {
        return new HttpRequestContext(headers, queryParams, method, path, contentType,
                value == null ? null : representation, responseEncoding, value);
    }

    public String paramString() {
        return queryParams.entrySet().stream()
                .map(entry -> String.format("%s=%s", entry.getKey(), entry.getValue()))
                .collect(Collectors.joining("&"));
    }

    @Override public String toString() {
        return "HttpRequestContext";
    }
}
