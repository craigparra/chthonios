package org.chthonios.iac.model.core;

/**
 * Spec for a {@link Template} resource, holding the template engine type, rendering mode,
 * MIME content type of the output, and the template definition body.
 *
 * @since 1.0.0
 */
public class TemplateSpec {

    /** The template engine type (e.g. {@code freemarker}, {@code mustache}, {@code velocity}). */
    public String type;
    /** The rendering mode (e.g. {@code inline}, {@code file}). */
    public String mode;
    /** The MIME content type produced by rendering this template. */
    public String contentType;
    /** The template definition body. */
    public String definition;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public TemplateSpec() {
    }

    /**
     * Constructs a {@code TemplateSpec} with the given type, mode, content type, and definition.
     *
     * @param type        the template engine type
     * @param mode        the rendering mode
     * @param contentType the output MIME content type
     * @param definition  the template body
     */
    public TemplateSpec(String type, String mode, String contentType, String definition) {
        this.type = type;
        this.mode = mode;
        this.contentType = contentType;
        this.definition = definition;
    }

    /**
     * Returns the template engine type.
     *
     * @return the type string
     */
    public String getType() {
        return type;
    }

    /**
     * Sets the template engine type.
     *
     * @param type the type string to set
     */
    public void setType(String type) {
        this.type = type;
    }

    /**
     * Returns the rendering mode.
     *
     * @return the mode string
     */
    public String getMode() {
        return mode;
    }

    /**
     * Sets the rendering mode.
     *
     * @param mode the mode string to set
     */
    public void setMode(String mode) {
        this.mode = mode;
    }

    /**
     * Returns the output MIME content type.
     *
     * @return the content type string
     */
    public String getContentType() {
        return contentType;
    }

    /**
     * Sets the output MIME content type.
     *
     * @param contentType the content type string to set
     */
    public void setContentType(String contentType) {
        this.contentType = contentType;
    }

    /**
     * Returns the template definition body.
     *
     * @return the definition string
     */
    public String getDefinition() {
        return definition;
    }

    /**
     * Sets the template definition body.
     *
     * @param definition the definition string to set
     */
    public void setDefinition(String definition) {
        this.definition = definition;
    }

    @Override
    public String toString() {
        return "TemplateSpec{" +
                "type='" + type + '\'' +
                ", mode='" + mode + '\'' +
                ", contentType='" + contentType + '\'' +
                ", definition='" + definition + '\'' +
                '}';
    }
}
