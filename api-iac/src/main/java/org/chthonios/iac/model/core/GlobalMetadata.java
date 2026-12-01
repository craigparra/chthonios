package org.chthonios.iac.model.core;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.Map;

/**
 * Metadata for cluster-scoped (global) resources. Extends {@link ResourceMetadata} but suppresses
 * the {@code namespace} field from JSON serialisation, since global resources are not namespaced.
 *
 * @since 1.0.0
 */
@JsonIgnoreProperties(value = {"namespace"})
public class GlobalMetadata extends ResourceMetadata {

    /** Namespace field — ignored for global resources; never serialised. */
    @JsonIgnore
    public String namespace;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public GlobalMetadata() {
    }

    /**
     * Constructs a {@code GlobalMetadata} with just a name.
     *
     * @param name the resource name
     */
    public GlobalMetadata(String name) {
        super(name, "");
    }

    /**
     * Constructs a {@code GlobalMetadata} with a name, labels, and annotations.
     *
     * @param name        the resource name
     * @param namespace   ignored for global resources
     * @param labels      the label map
     * @param annotations the annotation map
     */
    public GlobalMetadata(String name, String namespace, Map<String, String> labels, Map<String, Object> annotations) {
        super(name, "", labels, annotations);
    }

    @Override
    public String toString() {
        return "GlobalMetadata{" +
                "name='" + name + '\'' +
                ", labels=" + labels +
                ", annotations=" + annotations +
                '}';
    }
}
