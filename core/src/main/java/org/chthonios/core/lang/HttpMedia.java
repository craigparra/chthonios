package org.chthonios.core.lang;

import org.chthonios.core.model.HttpEncoding;

import java.util.Locale;

import static org.chthonios.core.model.HttpEncoding.*;

/** Classify an HTTP Content-Type independently of file extensions. */
public final class HttpMedia {
    private HttpMedia() {}

    /** Returns how to represent a body of a content type. An unknown type is treated as binary. */
    public static HttpEncoding infer(String contentType) {
        if (contentType == null) return BASE64;
        String type = contentType.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        if (type.indexOf('/') < 1) return BASE64;
        if (type.equals("application/json") || type.endsWith("+json")) return JSON;
        if (type.startsWith("text/") || type.endsWith("+xml") || type.endsWith("+yaml")) return TEXT;
        return switch (type) {
            case "application/xml", "application/yaml", "application/x-yaml",
                 "application/x-www-form-urlencoded", "application/n-triples",
                 "application/n-quads", "application/trig", "application/trix",
                 "application/turtle" -> TEXT;
            default -> BASE64;
        };
    }
}
