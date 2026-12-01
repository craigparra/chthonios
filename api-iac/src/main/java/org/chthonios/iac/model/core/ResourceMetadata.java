package org.chthonios.iac.model.core;

import java.util.Map;

/**
 * Metadata attached to every IAC resource, carrying the resource name, namespace,
 * label map, and annotation map. Serves as the base class for {@link GlobalMetadata}.
 *
 * @since 1.0.0
 */
public class ResourceMetadata {

    /** The unique resource name within its namespace. */
    public String name;
    /** The namespace that scopes this resource; defaults to {@code ""} for the root namespace. */
    public String namespace;
    /** Key-value label pairs used for selection and grouping. */
    public Map<String, String> labels;
    /** Key-value annotation pairs for storing arbitrary metadata. */
    public Map<String, Object> annotations;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public ResourceMetadata() {
    }

    /**
     * Constructs a {@code ResourceMetadata} with name and namespace.
     *
     * @param name      the resource name
     * @param namespace the resource namespace
     */
    public ResourceMetadata(String name, String namespace) {
        this.name = name;
        this.namespace = namespace;
    }

    /**
     * Constructs a fully-specified {@code ResourceMetadata}.
     *
     * @param name        the resource name
     * @param namespace   the resource namespace
     * @param labels      the label map
     * @param annotations the annotation map
     */
    public ResourceMetadata(String name, String namespace, Map<String, String> labels, Map<String, Object> annotations) {
        this.name = name;
        this.namespace = namespace;
        this.labels = labels;
        this.annotations = annotations;
    }

    /**
     * Returns the resource name.
     *
     * @return the name string
     */
    public String getName() {
        return name;
    }

    /**
     * Sets the resource name.
     *
     * @param name the name string to set
     */
    public void setName(String name) {
        this.name = name;
    }

    /**
     * Returns the resource namespace, defaulting to an empty string when {@code null}.
     *
     * @return the namespace string, never {@code null}
     */
    public String getNamespace() {
        return namespace != null ? namespace : "";
    }

    /**
     * Sets the resource namespace.
     *
     * @param namespace the namespace string to set
     */
    public void setNamespace(String namespace) {
        this.namespace = namespace;
    }

    /**
     * Returns the label map.
     *
     * @return the labels map, or {@code null} if not set
     */
    public Map<String, String> getLabels() {
        return labels;
    }

    /**
     * Sets the label map.
     *
     * @param labels the labels map to set
     */
    public void setLabels(Map<String, String> labels) {
        this.labels = labels;
    }

    /**
     * Returns the annotation map.
     *
     * @return the annotations map, or {@code null} if not set
     */
    public Map<String, Object> getAnnotations() {
        return annotations;
    }

    /**
     * Sets the annotation map.
     *
     * @param annotations the annotations map to set
     */
    public void setAnnotations(Map<String, Object> annotations) {
        this.annotations = annotations;
    }

    @Override
    public String toString() {
        return "ResourceMetadata{" +
                "name='" + name + '\'' +
                ", namespace='" + namespace + '\'' +
                ", labels=" + labels +
                ", annotations=" + annotations +
                '}';
    }
}
