package org.chthonios.core.model;

import com.fasterxml.jackson.annotation.JsonProperty;

/** How an HTTP body is represented in JSON. */
public enum HttpEncoding {
    @JsonProperty("json") JSON,
    @JsonProperty("UTF-8") TEXT,
    @JsonProperty("base64") BASE64
}
