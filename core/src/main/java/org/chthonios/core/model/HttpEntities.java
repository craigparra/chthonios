package org.chthonios.core.model;

import org.chthonios.core.lang.HttpMedia;
import org.springframework.util.MimeTypeUtils;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.StringNode;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.chthonios.core.model.HttpEncoding.*;

/** Conversion at the backend HTTP boundary, after transfer framing. */
public final class HttpEntities {
    private static final JsonMapper MAPPER = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS,
                    DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static final HttpFailure SIZE = new HttpFailure("SIZE", "HTTP entity exceeds size limit");
    private static final HttpFailure REPRESENTATION =
            new HttpFailure("REPRESENTATION", "Invalid HTTP entity representation");

    private HttpEntities() {}

    public static final class EncodingException extends IllegalArgumentException {
        private final HttpFailure failure;

        private EncodingException(HttpFailure failure) {
            super(failure.message());
            this.failure = failure;
        }

        public HttpFailure failure() {
            return failure;
        }
    }

    public static byte[] encode(HttpRequestContext request, String effectiveType, String coding, int limit) {
        JsonNode body = request.body();
        if (body == null) return null;
        HttpEncoding encoding = request.encoding() == null ? HttpMedia.infer(effectiveType) : request.encoding();
        if ((encoding != JSON && !body.isString()) || (encoding != BASE64 && !identity(coding)))
            throw new EncodingException(REPRESENTATION);
        byte[] bytes;
        try {
            bytes = switch (encoding) {
                case JSON -> encodeString(MAPPER.writeValueAsString(body), UTF_8);
                case TEXT -> encodeString(body.stringValue(), charset(effectiveType));
                case BASE64 -> binary(body.stringValue(), coding);
            };
        } catch (CharacterCodingException | IllegalArgumentException | JacksonException invalid) {
            throw new EncodingException(REPRESENTATION);
        }
        if (bytes.length > limit) throw new EncodingException(SIZE);
        return bytes;
    }

    private static byte[] binary(String value, String coding) {
        if (coding != null) {
            for (String token : coding.split(",", -1)) {
                if (!token.trim().matches("[!#$%&'*+.^_`|~a-zA-Z0-9-]+"))
                    throw new IllegalArgumentException();
            }
        }
        byte[] decoded = Base64.getDecoder().decode(value);
        // The JDK decoder also accepts omitted padding and nonzero pad bits.
        if (!Base64.getEncoder().encodeToString(decoded).equals(value)) throw new IllegalArgumentException();
        return decoded;
    }

    private static byte[] encodeString(String text, Charset charset) throws CharacterCodingException {
        var buffer = charset.newEncoder().encode(CharBuffer.wrap(text));
        byte[] bytes = new byte[buffer.remaining()];
        buffer.get(bytes);
        return bytes;
    }

    private static Charset charset(String type) {
        Charset charset = type == null ? null : MimeTypeUtils.parseMimeType(type).getCharset();
        return charset == null ? UTF_8 : charset;
    }

    private static boolean identity(String coding) {
        return coding == null || "identity".equalsIgnoreCase(coding.trim());
    }

    /** Pass null for absent entities, including HEAD. Keep the original coded bytes for fallback. */
    public static HttpResponseContext decode(int status, Map<String, List<String>> headers, byte[] entity,
                                             HttpEncoding requested, int limit) {
        var metadata = new LinkedHashMap<>(headers);
        String type = header(metadata, "Content-Type");
        metadata.keySet().removeIf("Content-Type"::equalsIgnoreCase);
        if (entity == null || status < 200 || status == 204 || status == 205 || status == 304)
            return new HttpResponseContext(status, metadata, type, null, null, null);
        if (entity.length > limit)
            return new HttpResponseContext(status, metadata, type, null, null, SIZE);

        HttpEncoding encoding = requested == null ? HttpMedia.infer(type) : requested;
        if (encoding != BASE64) {
            String coding = header(metadata, "Content-Encoding");
            try {
                byte[] bytes = entity;
                if (!identity(coding)) {
                    if (!"gzip".equalsIgnoreCase(coding.trim())) throw new IOException();
                    try (var gzip = new GZIPInputStream(new ByteArrayInputStream(entity))) {
                        bytes = gzip.readNBytes(limit);
                        if (gzip.read() != -1)
                            return new HttpResponseContext(status, metadata, type, null, null, SIZE);
                    }
                }
                JsonNode body = null;
                if (encoding == JSON) {
                    try {
                        String value = UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
                        body = MAPPER.readTree(value);
                        if (body == null || body.isMissingNode()) throw new IllegalArgumentException();
                    } catch (JacksonException | CharacterCodingException | IllegalArgumentException invalid) {
                        if (requested != null) throw invalid;
                        encoding = TEXT;
                    }
                }
                if (encoding == TEXT)
                    body = StringNode.valueOf(charset(type).newDecoder().decode(ByteBuffer.wrap(bytes)).toString());
                metadata.keySet().removeIf("Content-Encoding"::equalsIgnoreCase);
                return new HttpResponseContext(status, metadata, type, encoding, body, null);
            } catch (IOException | IllegalArgumentException | JacksonException invalid) {
                if (requested != null)
                    return new HttpResponseContext(status, metadata, type, null, null, REPRESENTATION);
            }
        }
        return new HttpResponseContext(status, metadata, type, BASE64,
                StringNode.valueOf(Base64.getEncoder().encodeToString(entity)), null);
    }

    private static String header(Map<String, List<String>> headers, String name) {
        var values = new java.util.ArrayList<String>();
        for (var entry : headers.entrySet()) {
            if (!name.equalsIgnoreCase(entry.getKey())) continue;
            values.addAll(entry.getValue());
        }
        return values.isEmpty() ? null : String.join(", ", values);
    }
}
