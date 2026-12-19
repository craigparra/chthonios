package org.chthonios.iac.service;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import com.networknt.schema.InputFormat;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.model.core.ResourceSchema;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Component
public class ResourceSchemaValidator {

    private final ObjectMapper objectMapper;
    private final ResourceLocalCache resourceLocalCache;

    public ResourceSchemaValidator(ObjectMapper objectMapper, ResourceLocalCache resourceLocalCache) {
        this.objectMapper = objectMapper;
        this.resourceLocalCache = resourceLocalCache;
    }

    private Function<String, JsonSchema> compiler(List<ResourceSchema> resourceSchemas) {
        Map<String, Map<String, Object>> schemas = new HashMap<>();
        for (var resourceSchema : resourceSchemas) {
            var schema = schemaOf(resourceSchema);
            if (schema.get("$id") != null) schemas.put(schema.get("$id").toString(), schema);
        }

        // Only the schemas that one refers to are written out, as there can be many.
        var factory = JsonSchemaFactory.getInstance(
                SpecVersion.VersionFlag.V202012,
                builder -> builder.schemaLoaders(schemaLoaders -> schemaLoaders.schemas(schemas::get, objectMapper::writeValueAsString))
        );
        return factory::getSchema;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> schemaOf(ResourceSchema resourceSchema) {
        var schema = resourceSchema.getSpec().getSchema();
        return schema instanceof Map<?, ?> map ? (Map<String, Object>) map
                : objectMapper.convertValue(schema, new TypeReference<Map<String, Object>>(){});
    }

    /**
     * Validates a document.
     *
     * @param json   the document
     * @param schema the schema, as the text that a {@link ResourceSchema} holds
     * @throws BadRequestException if the document doesn't match the schema
     */
    public void validate(String json, String schema) throws Exception {
        var jsonSchema = resourceLocalCache.getCompiledSchema(schema, this::compiler);
        var msgs = jsonSchema.validate(json, InputFormat.JSON);
        if (!msgs.isEmpty()) {
            throw new BadRequestException(msgs.stream().map(ValidationMessage::toString).collect(Collectors.joining(";\n")));
        }
    }
}
