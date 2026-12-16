package org.chthonios.core.bus.lang;

import org.junit.jupiter.api.Test;

import static org.chthonios.core.lang.HttpMedia.infer;
import static org.chthonios.core.model.HttpEncoding.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

class HttpMediaTest {
    @Test void mediaMatrix() {
        assertEquals(JSON, infer("Application/Problem+Json; charset=UTF-8"));
        assertEquals(JSON, infer("application/json"));
        for (String type : new String[]{"text/turtle", "application/xml", "application/rdf+xml",
                "application/yaml", "application/x-yaml", "application/x-www-form-urlencoded",
                "application/n-triples", "application/n-quads", "application/trig", "TEXT/plain; charset=ascii"})
            assertEquals(TEXT, infer(type), type);
        assertEquals(BASE64, infer(null));
        assertEquals(BASE64, infer("application/unknown"));
    }
}
