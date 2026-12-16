package org.chthonios.core.bus.model;

import org.chthonios.core.model.*;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.StringNode;

import java.io.ByteArrayOutputStream;
import java.util.*;
import java.util.zip.GZIPOutputStream;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.chthonios.core.model.HttpEncoding.*;
import static org.chthonios.core.model.HttpEntities.*;
import static org.junit.jupiter.api.Assertions.*;

class HttpEntitiesTest {
    private final HttpRequestContext request = new HttpRequestContext(null, null, null, "/", null);
    private final Map<String,List<String>> json = Map.of("Content-Type", List.of("application/json"));

    @Test void strictAndInferred() {
        byte[] badJson = "1 true".getBytes(UTF_8);
        assertEquals(TEXT, decode(200, json, badJson, null, 100).encoding());
        var failed = decode(422, json, badJson, JSON, 100);
        assertEquals("REPRESENTATION", failed.failure().code());
        assertEquals(422, failed.status());
        assertEquals("application/json", failed.contentType());
        assertTrue(failed.headers().isEmpty());
        byte[] undecodable = {(byte) 0xff};
        assertEquals(BASE64, decode(200, json, undecodable, null, 100).encoding());
        assertEquals("REPRESENTATION", decode(200, json, undecodable, TEXT, 100).failure().code());
        for (String value : List.of("null", "\"{}\"", "0.1234567890123456789", "[0.1234567890123456789]")) {
            byte[] bytes = value.getBytes(UTF_8);
            var result = decode(200, json, bytes, null, 100);
            assertEquals(JSON, result.encoding());
            assertArrayEquals(bytes, encode(request.withJson(result.body()), null, null, 100));
        }
    }

    @Test void charsetAndRequestValidation() {
        String type = "text/plain; Charset=\"ISO-8859-1\"";
        byte[] bytes = {(byte) 233, 13, 10};
        var result = decode(200, Map.of("content-type", List.of(type)), bytes, null, 100);
        assertEquals("é\r\n", result.body().stringValue());
        assertArrayEquals(bytes, encode(request.withText("é\r\n"), type, null, 100));
        assertEquals(BASE64, decode(200, Map.of("content-type", List.of("text/plain;charset=unknown")),
                bytes, null, 100).encoding());
        assertThrows(EncodingException.class, () -> encode(request.withText("€"), type, null, 100));
        assertThrows(EncodingException.class, () -> encode(request.withText("secret"), type, "gzip", 100));
        assertThrows(EncodingException.class, () -> encode(new HttpRequestContext(null, null, null, "/",
                null, BASE64, null, StringNode.valueOf("!")), null, null, 100));
        assertEquals("SIZE", assertThrows(EncodingException.class,
                () -> encode(request.withText("é"), null, null, 1)).failure().code());
    }

    @Test void requireStandardBase64() {
        for (String invalid : List.of("YQ", "YR==")) {
            var body = new HttpRequestContext(null, null, null, "/", null, BASE64, null, StringNode.valueOf(invalid));
            assertThrows(EncodingException.class, () -> encode(body, null, null, 20));
        }
    }

    @Test void validateCoding() {
        var binary = request.withBytes(new byte[]{1});
        assertThrows(EncodingException.class, () -> encode(binary, null, "bad coding", 20));
        assertArrayEquals(new byte[]{1}, encode(binary, null, "br", 20));
        var coded = Map.of("Content-Encoding", List.of("br"), "Content-Type", List.of("text/plain"));
        assertEquals(BASE64, decode(200, coded, new byte[]{1}, null, 20).encoding());
        assertEquals("REPRESENTATION", decode(200, coded, new byte[]{1}, TEXT, 20).failure().code());
    }

    @Test void decodeOnlyCharset() {
        var invalid = assertThrows(EncodingException.class,
                () -> encode(request.withText("text"), "text/plain;charset=ISO-2022-CN", null, 100));
        assertEquals("REPRESENTATION", invalid.failure().code());
    }

    @Test void gzipSuffix() throws Exception {
        var headers = Map.of("Content-Type", List.of("text/plain"), "Content-Encoding", List.of("gzip"));
        var output = new ByteArrayOutputStream();
        for (int i = 0; i < 2; i++) {
            try (var gzip = new GZIPOutputStream(output)) { gzip.write('a'); }
        }
        assertEquals("aa", decode(200, headers, output.toByteArray(), TEXT, 100).body().stringValue());
        output.write(1);
        var malformed = output.toByteArray();
        var failed = decode(200, headers, malformed, TEXT, 100);
        assertNotNull(failed.failure());
        assertEquals("REPRESENTATION", failed.failure().code());
        var fallback = decode(200, headers, malformed, null, 100);
        assertEquals(BASE64, fallback.encoding());
        assertArrayEquals(malformed, Base64.getDecoder().decode(fallback.body().stringValue()));
        assertEquals(List.of("gzip"), fallback.headers().get("Content-Encoding"));
    }

    @Test void gzipLimits() throws Exception {
        var headers = Map.of("Content-Type", List.of("text/plain"), "CONTENT-encoding", List.of("gzip"));
        var output = new ByteArrayOutputStream();
        String text = "é\r\n".repeat(100);
        try (var gzip = new GZIPOutputStream(output)) { gzip.write(text.getBytes(UTF_8)); }
        byte[] compressed = output.toByteArray();
        var binary = decode(200, headers, compressed, BASE64, 100);
        assertEquals(List.of("gzip"), binary.headers().get("CONTENT-encoding"));
        assertArrayEquals(compressed, Base64.getDecoder().decode(binary.body().stringValue()));
        assertArrayEquals(compressed, encode(request.withBytes(compressed), null, "gzip", 100));
        assertEquals("SIZE", decode(200, headers, compressed, null, 100).failure().code());
        assertEquals("SIZE", decode(200, headers, compressed, BASE64, 5).failure().code());
        var plain = decode(200, headers, compressed, null, 400);
        assertTrue(plain.headers().isEmpty());
        assertEquals(text, plain.body().stringValue());
        compressed[0] = 0;
        assertEquals("REPRESENTATION", decode(200, headers, compressed, TEXT, 500).failure().code());
        var fallback = decode(200, headers, compressed, null, 500);
        assertArrayEquals(compressed, Base64.getDecoder().decode(fallback.body().stringValue()));
        assertEquals(List.of("gzip"), fallback.headers().get("CONTENT-encoding"));
    }

    @Test void zeroBytes() {
        assertNull(encode(request, null, null, 100));
        assertEquals("", decode(200, json, new byte[0], TEXT, 100).body().stringValue());
        assertEquals("", decode(200, Map.of(), new byte[0], null, 100).body().stringValue());
        for (int status : List.of(200, 204, 304)) {
            var result = decode(status, json, status == 200 ? null : new byte[0], JSON, 100);
            assertNull(result.body());
            assertNull(result.encoding());
            assertNull(result.failure());
        }
    }

    @Test void snapshotIsolation() {
        var input = JsonMapper.builder().build().createObjectNode();
        var nested = input.putArray("items").add("a");
        var values = new ArrayList<>(List.of("v"));
        var req = request.withJson(input);
        var response = new HttpResponseContext(200, Map.of("ETag", values), null, JSON, input, null);
        nested.add("b");
        values.clear();
        assertEquals(1, req.body().get("items").size());
        assertEquals(1, response.body().get("items").size());
        assertEquals(List.of("v"), response.headers().get("ETag"));
    }
}
