package org.chthonios.core.bus.model;

import org.chthonios.core.conf.jackson.JacksonConf;
import org.chthonios.core.model.*;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.NullNode;
import tools.jackson.databind.node.StringNode;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class HttpContextJsonTest {
    final JsonMapper mapper = new JacksonConf().objectMapper();
    final HttpRequestContext noBody = new HttpRequestContext(null, null, null, "/", null);

    JsonNode wire(Object value) {
        return mapper.readTree(mapper.writeValueAsString(value));
    }

    @Test void presenceAndScalars() {
        assertFalse(wire(noBody).has("body"));
        var jsonNull = noBody.withJson(NullNode.getInstance());
        assertTrue(wire(jsonNull).required("body").isNull());
        assertTrue(mapper.readValue(mapper.writeValueAsString(jsonNull), HttpRequestContext.class).body().isNull());
        assertNull(mapper.readValue("{\"body\":null}", HttpRequestContext.class).body());
        assertNull(mapper.readValue("{}", HttpRequestContext.class).body());
        var jsonString = noBody.withJson(StringNode.valueOf("false"));
        assertEquals("false", wire(jsonString).get("body").stringValue());
        var precise = mapper.readValue("{\"body\":[null,{\"n\":1.1234567890123456789012}]}", HttpRequestContext.class);
        assertEquals(new BigDecimal("1.1234567890123456789012"), precise.body().at("/1/n").decimalValue());
        assertTrue(precise.body().get(0).isNull());
        assertEquals("", wire(noBody.withBytes(new byte[0])).required("body").stringValue());
        var response = new HttpResponseContext(200, Map.of("Link", List.of("a","b")), null, HttpEncoding.JSON, jsonNull.body(), null);
        var copy = mapper.readValue(mapper.writeValueAsString(response), HttpResponseContext.class);
        assertEquals(List.of("a","b"), copy.headers().get("Link"));
        assertTrue(copy.body().isNull());
    }

    @Test void legacyText() {
        var legacyString = new HttpRequestContext(null, null, null, "/", "{\"number\":1}");
        assertEquals("UTF-8", wire(legacyString).get("encoding").stringValue());
        assertEquals("{\"number\":1}", wire(legacyString).get("body").stringValue());
        assertEquals("GET", legacyString.method());
    }
}
