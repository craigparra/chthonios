package org.chthonios.core.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.annotation.JsonDeserialize;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A backend's reply, or the reason that there is none. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record HttpResponseContext(Integer status, Map<String, List<String>> headers,
                                  String contentType, HttpEncoding encoding,
                                  @JsonDeserialize(using = HttpContextJson.class) JsonNode body,
                                  HttpFailure failure) {
    /** Copies the headers and body. */
    public HttpResponseContext {
        if (headers != null) {
            var copy = new LinkedHashMap<String, List<String>>();
            headers.forEach((key, values) -> copy.put(key, List.copyOf(values)));
            headers = HttpContextJson.snapshot(copy);
        }
        body = HttpContextJson.snapshot(body, encoding);
    }

    @Override public JsonNode body() {
        return body == null ? null : body.deepCopy();
    }

    @Override public String toString() {
        return "HttpResponseContext[status=" + status + "]";
    }
}
