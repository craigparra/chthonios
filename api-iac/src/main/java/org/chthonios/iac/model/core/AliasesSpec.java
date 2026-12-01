package org.chthonios.iac.model.core;

import java.util.List;

/**
 * Spec for an {@link Aliases} resource, recording the API version, kind, and list of alias
 * names that may be used to reference resources of that type.
 *
 * @since 1.0.0
 */
public class AliasesSpec {

    /** The API version this alias mapping applies to. */
    public String apiVersion;
    /** The resource kind this alias mapping applies to. */
    public String kind;
    /** The list of alias names for this API version and kind. */
    public List<String> names;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public AliasesSpec() {
    }

    /**
     * Constructs an {@code AliasesSpec} with the given API version, kind, and alias names.
     *
     * @param apiVersion the API version string
     * @param kind       the resource kind
     * @param names      the list of alias names
     */
    public AliasesSpec(String apiVersion, String kind, List<String> names) {
        this.apiVersion = apiVersion;
        this.kind = kind;
        this.names = names;
    }

    /**
     * Returns the API version.
     *
     * @return the API version string
     */
    public String getApiVersion() {
        return apiVersion;
    }

    /**
     * Sets the API version.
     *
     * @param apiVersion the API version string to set
     */
    public void setApiVersion(String apiVersion) {
        this.apiVersion = apiVersion;
    }

    /**
     * Returns the resource kind.
     *
     * @return the kind string
     */
    public String getKind() {
        return kind;
    }

    /**
     * Sets the resource kind.
     *
     * @param kind the kind string to set
     */
    public void setKind(String kind) {
        this.kind = kind;
    }

    /**
     * Returns the list of alias names.
     *
     * @return the alias name list
     */
    public List<String> getNames() {
        return names;
    }

    /**
     * Sets the list of alias names.
     *
     * @param names the alias name list to set
     */
    public void setNames(List<String> names) {
        this.names = names;
    }
}
