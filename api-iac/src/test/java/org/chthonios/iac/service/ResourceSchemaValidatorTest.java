package org.chthonios.iac.service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.model.core.GlobalMetadata;
import org.chthonios.iac.model.core.ResourceSchema;
import org.chthonios.iac.model.core.ResourceSchemaSpec;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ResourceSchemaValidatorTest {

    private static final int DEPTH = 10;

    /** Each schema refers to the next one six times, so 6^10 paths lead to the last. */
    @Test
    void aCompiledSchemaDoesNotHoldACopyOfEverySchemaItLeadsTo() throws Exception {
        var mapper = JsonMapper.builder().build();
        var schemas = new ArrayList<ResourceSchema>();
        for (int i = 0; i < DEPTH; i++) {
            var next = Map.of("$ref", id(i + 1));
            schemas.add(schema(i, Map.of("$id", id(i), "type", "object", "properties",
                    Map.of("a", next, "b", next, "c", next, "d", next, "e", next, "f", next))));
        }
        schemas.add(schema(DEPTH, Map.of("$id", id(DEPTH), "type", "string")));
        var repository = mock(ResourceRepository.class);
        when(repository.queryKindredResources(ResourceSchema.class)).thenReturn(List.copyOf(schemas));
        var validator = new ResourceSchemaValidator(mapper, new ResourceLocalCache(repository));
        var first = mapper.writeValueAsString(schemas.getFirst().getSpec().getSchema());

        assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
            validator.validate(nested("\"text\""), first);
            assertThrows(BadRequestException.class, () -> validator.validate(nested("1"), first));
        });
    }

    @Test
    void errorsHaveAPathAndTheSchemasOwnMessageAndNullableIsHonoured() throws Exception {
        var mapper = JsonMapper.builder().build();
        var schema = schema(0, Map.of("$id", id(0), "type", "object", "properties", Map.of(
                "plain", Map.of("type", "string"),
                "nullable", Map.of("type", "string", "nullable", true),
                "custom", Map.of("type", "string", "message", Map.of("type", "must be text")))));
        var repository = mock(ResourceRepository.class);
        when(repository.queryKindredResources(ResourceSchema.class)).thenReturn(List.of(schema));
        var validator = new ResourceSchemaValidator(mapper, new ResourceLocalCache(repository));
        var text = mapper.writeValueAsString(schema.getSpec().getSchema());

        validator.validate("{\"nullable\":null}", text);
        var plain = assertThrows(BadRequestException.class, () -> validator.validate("{\"plain\":1}", text));
        assertTrue(plain.getMessage().startsWith("$.plain: "), plain.getMessage());
        var custom = assertThrows(BadRequestException.class, () -> validator.validate("{\"custom\":1}", text));
        assertTrue(custom.getMessage().contains("must be text"), custom.getMessage());
    }

    private static String id(int i) { return "https://example.org/schemas/s" + i; }

    private static String nested(String leaf) {
        return "{\"a\":".repeat(DEPTH) + leaf + "}".repeat(DEPTH);
    }

    private static ResourceSchema schema(int i, Map<String, Object> schema) {
        var spec = new ResourceSchemaSpec();
        spec.setSchema(schema);
        return new ResourceSchema(new GlobalMetadata("s" + i), spec);
    }
}
