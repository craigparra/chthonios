package org.chthonios.iac.service;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import com.networknt.schema.InputFormat;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import org.chthonios.core.lang.BadRequestException;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;
import java.util.stream.Collectors;

@Component
public class ResourceSchemaValidator {

    private final ObjectMapper objectMapper;
    private final ResourceLocalCache resourceLocalCache;

    public ResourceSchemaValidator(ObjectMapper objectMapper, ResourceLocalCache resourceLocalCache) {
        this.objectMapper = objectMapper;
        this.resourceLocalCache = resourceLocalCache;
    }

    private JsonSchemaFactory getSchemaFactory() throws Exception {
        Map<String, String> schemas = new HashMap<>();
        var resourceSchemas = resourceLocalCache.getResourceSchemas();
        synchronized (resourceSchemas) {
            for (var resourceSchema : resourceSchemas) {
                var schema = objectMapper.convertValue(resourceSchema.getSpec().getSchema(), new TypeReference<Map<String, Object>>(){});
                if (schema.get("$id") != null)
                    schemas.put(schema.get("$id").toString(), objectMapper.writeValueAsString(schema));
            }
        }

        return JsonSchemaFactory.getInstance(
                SpecVersion.VersionFlag.V202012,
                builder -> builder.schemaLoaders(schemaLoaders -> schemaLoaders.schemas(schemas))
        );
    }

    public void validate(String json, String schema) throws Exception {
        var jsonSchema = getSchemaFactory().getSchema(schema);
        var msgs = jsonSchema.validate(json, InputFormat.JSON);
        if (!msgs.isEmpty()) {
            throw new BadRequestException(msgs.stream().map(ValidationMessage::toString).collect(Collectors.joining(";\n")));
        }
    }
}
