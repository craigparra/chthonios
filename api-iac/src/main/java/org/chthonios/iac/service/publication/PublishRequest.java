package org.chthonios.iac.service.publication;

import org.chthonios.core.lang.BadRequestException;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.*;

import static org.chthonios.core.bus.Headers.*;

/** Operation metadata is separate from the caller's JSON, even for a document shaped like an exchange. */
public record PublishRequest(String type, String verb, JsonNode data, boolean dryRun) {
    public static final String API = "iac.chthonios.org/v1";
    public static final String KIND = "CloudEventDestination";
    public static final String VERB = "publish";
    public static final Set<String> HEADERS = Set.of(IAC_API_VERSION, IAC_NAMESPACE, IAC_KIND, IAC_NAME,
            IAC_VERB, IAC_DRY_RUN, "dryrun", "drrun", CORRELATION_ID, "ce-type", "ce-verb");
    private static final Set<String> PREVIEW_FLAGS = Set.of(IAC_DRY_RUN, "dryrun", "drrun");
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    /** Reads a publish request from its CloudEvent headers and a body holding one JSON value. */
    public static PublishRequest read(Map<String, String> headers, String input, boolean dryRun) throws BadRequestException {
        if (input == null || input.isBlank()) throw new BadRequestException("Missing publication data");
        try {
            return new PublishRequest(headers.get("ce-type"), headers.get("ce-verb"), JSON.readTree(input), dryRun);
        } catch (JacksonException invalid) {
            throw new BadRequestException("Expected one JSON value");
        }
    }

    /** Check before Camel's case-insensitive header map can collapse duplicate SDK keys. */
    public static Map<String, String> metadata(Map<String, ?> headers) throws BadRequestException {
        var selected = new HashMap<String, String>();
        for (var entry : headers.entrySet()) {
            String name = entry.getKey().toLowerCase(Locale.ROOT);
            if (!HEADERS.contains(name)) continue;
            Object value = entry.getValue();
            if (PREVIEW_FLAGS.contains(name) && value instanceof Boolean) value = value.toString();
            if (!(value instanceof String text) || text.isBlank() || text.contains(",")
                    || selected.put(name, text) != null) {
                throw new BadRequestException("Invalid or ambiguous publication header");
            }
        }
        return selected;
    }

    /** Returns a selector given as an argument, a header or both. Refuses two different values. */
    public static String selector(String argument, String header) throws BadRequestException {
        if (header != null && argument != null && !argument.equals(header)) {
            throw new BadRequestException("Conflicting publication selectors");
        }
        return header == null ? argument : header;
    }

    /** Returns whether any dry run header is set to true. */
    public static boolean preview(Map<String, ?> headers) throws BadRequestException {
        boolean requested = false;
        for (var entry : headers.entrySet()) {
            if (PREVIEW_FLAGS.contains(entry.getKey().toLowerCase(Locale.ROOT))) {
                requested |= preview(String.valueOf(entry.getValue()));
            }
        }
        return requested;
    }

    /** Reads a dry run flag. Refuses any value except true and false. */
    public static boolean preview(String value) throws BadRequestException {
        if (value == null || "false".equalsIgnoreCase(value)) return false;
        if ("true".equalsIgnoreCase(value)) return true;
        throw new BadRequestException("Invalid publication dry run flag");
    }
}
