package org.chthonios.iac.model.core;

/**
 * Spec for a {@link ResourceSchema} resource, holding the schema type identifier and the
 * opaque schema definition (e.g. a JSON Schema object or an OpenAPI schema map).
 *
 * @since 1.0.0
 */
public class ResourceSchemaSpec {

    /** The schema type identifier (e.g. {@code json-schema}, {@code openapi}). */
    public String type;
    /** The opaque schema definition object. */
    public Object schema;

    /**
     * Returns the schema type identifier.
     *
     * @return the type string
     */
    public String getType() {
        return type;
    }

    /**
     * Sets the schema type identifier.
     *
     * @param type the type string to set
     */
    public void setType(String type) {
        this.type = type;
    }

    /**
     * Returns the opaque schema definition.
     *
     * @return the schema object
     */
    public Object getSchema() {
        return schema;
    }

    /**
     * Sets the opaque schema definition.
     *
     * @param schema the schema object to set
     */
    public void setSchema(Object schema) {
        this.schema = schema;
    }
}
