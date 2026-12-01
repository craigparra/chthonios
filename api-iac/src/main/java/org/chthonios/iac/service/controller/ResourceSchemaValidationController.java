package org.chthonios.iac.service.controller;

import org.chthonios.iac.model.core.ResourceSchema;
import tools.jackson.databind.ObjectMapper;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.core.lang.ResourceNotFoundException;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.service.ResourceLocalCache;
import org.chthonios.iac.service.ResourceSchemaValidator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Decorator controller that validates a resource's spec against its registered JSON schema
 * before delegating create and update operations.
 *
 * <p>Looks up the applicable {@link ResourceSchema} from
 * {@link ResourceLocalCache} using the resource's kind. If a schema is found, the spec is
 * validated using the {@code networknt/json-schema-validator} library and a
 * {@link org.chthonios.core.lang.BadRequestException} is thrown for any validation errors.</p>
 *
 * @since 1.0.0
 */
public class ResourceSchemaValidationController extends DelegatingController {

    private final Logger logger = LoggerFactory.getLogger(ResourceSchemaValidationController.class);
    protected ResourceLocalCache resourceLocalCache;
    protected ObjectMapper objectMapper;
    private final ResourceSchemaValidator schemaValidator;

    public ResourceSchemaValidationController(ResourceController delegate, ResourceLocalCache resourceLocalCache,
                                              ObjectMapper objectMapper, ResourceSchemaValidator schemaValidator) {
        super(delegate);
        this.resourceLocalCache = resourceLocalCache;
        this.objectMapper = objectMapper;
        this.schemaValidator = schemaValidator;
    }

    protected Resource beforeCreate(Resource resource) throws Exception {
        validateResource(resource, "create");
        return resource;
    }

    protected Resource afterCreate(Resource resource) throws Exception {
        validateResource(resource, "create");
        return resource;
    }

    public Resource updateResource(Resource resource) throws Exception {
        validateResource(resource, "update");
        return afterUpdate(delegate.updateResource(beforeUpdate(resource)));
    }

    protected Resource afterUpdate(Resource resource) throws Exception {
        validateResource(resource, "update");
        return resource;
    }

    protected Resource afterPatch(Resource resource) throws Exception {
        validateResource(resource, "patch");
        return resource;
    }

    protected Object beforeExecute(String namespace, String name, String verb, Object context) throws Exception {
        validateResource(context, verb);
        return context;
    }

    private void validateResource(Object resource, String verb) throws Exception {
        try {
            var name = "context";
            if (resource instanceof Resource it) name = it.getMetadata().getName();

            var escapedName = getApiVersion().replace("/", "-").replace(".", "-") + "-" + getKind();
            var resourceSchema = resourceLocalCache.getResourceSchema(escapedName + "-" + verb);

            if (resourceSchema == null && !verb.equals("update")) {
                resourceSchema = resourceLocalCache.getResourceSchema(escapedName);
            }

            if (resourceSchema != null) {
                String json = objectMapper.writeValueAsString(resource);
                String schema = objectMapper.writeValueAsString(resourceSchema.getSpec().getSchema());

                try {
                    schemaValidator.validate(json, schema);
                } catch (BadRequestException e) {
                    throw new BadRequestException(String.format("Resource schema validation failed for %s/%s/%s on verb %s, errors are:\n%s", getApiVersion(), getKind(), name, verb, e.getMessage()));
                }
            }
        } catch (ResourceNotFoundException e) {
            logger.warn("No ResourceSchema found for {}/{}", getApiVersion(), getKind());
        }
    }
}
