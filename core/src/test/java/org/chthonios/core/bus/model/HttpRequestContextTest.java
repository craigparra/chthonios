package org.chthonios.core.bus.model;

import org.chthonios.core.model.HttpRequestContext;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.ActiveProfiles;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.junit.jupiter.api.Assertions.*;

@ActiveProfiles(PROFILE_IN_MEMORY)
class HttpRequestContextTest {

    @Test
    void paramString_emptyQueryParams_returnsEmptyString() {
        var ctx = new HttpRequestContext(Map.of(), Map.of(), "GET", "/path", null);
        assertEquals("", ctx.paramString());
    }

    @Test
    void paramString_singleParam_returnsKeyEqualsValue() {
        var ctx = new HttpRequestContext(Map.of(), Map.of("foo", "bar"), "GET", "/path", null);
        assertEquals("foo=bar", ctx.paramString());
    }

    @Test
    void paramString_multipleParams_returnAmpersandJoinedString() {
        // Use LinkedHashMap to guarantee insertion-order for assertion stability
        Map<String, String> params = new LinkedHashMap<>();
        params.put("a", "1");
        params.put("b", "2");
        params.put("c", "3");
        var ctx = new HttpRequestContext(Map.of(), params, "POST", "/path", "body");
        assertEquals("a=1&b=2&c=3", ctx.paramString());
    }

    @Test
    void record_accessors_returnConstructorValues() {
        Map<String, String> headers = Map.of("Authorization", "Bearer token");
        Map<String, String> params  = Map.of("limit", "10");
        var ctx = new HttpRequestContext(headers, params, "DELETE", "/res/1", "payload");
        assertEquals(headers,    ctx.headers());
        assertEquals(params,     ctx.queryParams());
        assertEquals("DELETE",   ctx.method());
        assertEquals("/res/1",   ctx.path());
        assertEquals("payload",  ctx.body().stringValue());
    }
}
