package org.chthonios.iac.model.core;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.apache.commons.lang3.StringUtils;

/**
 * IAC resource representing a namespace, which is a logical isolation boundary for
 * namespace-scoped resources. Global resource; the {@code spec} field is suppressed from
 * serialisation. Provides static utilities for normalising namespace strings.
 *
 * @since 1.0.0
 */
@JsonIgnoreProperties(value = {"spec"})
public class Namespace extends GlobalResource {

    /** Null spec — suppressed from serialisation. */
    @JsonIgnore
    public NullSpec spec;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public Namespace() {
    }

    /**
     * Constructs a {@code Namespace} with the given global metadata.
     *
     * @param metadata the global metadata for this namespace resource
     */
    public Namespace(GlobalMetadata metadata) {
        super("iac.chthonios.org/v1", "Namespace", metadata);
    }

    /**
     * Returns the null spec (always {@code null} — namespaces have no spec).
     *
     * @return {@code null}
     */
    @Override
    public NullSpec getSpec() {
        return spec;
    }

    /**
     * Sets the null spec.
     *
     * @param spec the null spec (ignored)
     */
    public void setSpec(NullSpec spec) {
        this.spec = spec;
    }

    /**
     * Normalises a namespace string, returning {@code "default"} when the input is null or empty.
     *
     * @param namespace the namespace string to normalise
     * @return the normalised namespace, defaulting to {@code "default"}
     */
    public static String normalise(String namespace) {
        return StringUtils.isNotEmpty(namespace) ? namespace : "default";

    }

    /**
     * Converts a namespace string to its SQL-safe form, returning an empty string for
     * {@code null} or {@code "default"} (which maps to the root namespace in the data store).
     *
     * @param namespace the namespace string to convert
     * @return the SQL-safe namespace, or an empty string for the default namespace
     */
    public static String sqlise(String namespace) {
        if (namespace == null || namespace.equalsIgnoreCase("default")) return "";
        return namespace;
    }
}
