package org.chthonios.iac.model.core;

import java.util.List;

/**
 * Spec for a {@link CustomResourceDefinition}, capturing all registration parameters: whether
 * the resource is cluster-scoped (global), its API version, kind name, aliases, allowed verbs,
 * validation schema, advice intercepts, and whether processing is asynchronous.
 *
 * @since 1.0.0
 */
public class CustomResourceDefinitionSpec {

    /** Whether this CRD is cluster-scoped (global) rather than namespace-scoped. */
    boolean global = false;
    /** The API version for this custom resource kind. */
    String apiVersion;
    /** The kind name for this custom resource. */
    String kind;
    /** Optional alias names for this kind. */
    List<String> aliases;
    /** The list of allowed verbs; defaults to the standard CRUD set. */
    List<String> verbs = List.of("create", "update", "delete", "delete-collection","get", "list");
    /** Optional JSON/YAML schema for validating resource specs. */
    ResourceSchemaSpec schema;
    /** Advice intercepts to run before or after specific verbs. */
    List<CustomResourceAdvice> advice;
    /** Whether verb processing for this resource is asynchronous. */
    boolean asynchronous = false;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public CustomResourceDefinitionSpec() {
    }

    /**
     * Constructs a fully-specified CRD spec.
     *
     * @param global       {@code true} if the resource is cluster-scoped
     * @param apiVersion   the API version string
     * @param kind         the kind name
     * @param aliases      optional alias names; may be {@code null}
     * @param verbs        the allowed verbs; defaults to standard set if {@code null}
     * @param advice       advice intercepts; defaults to empty list if {@code null}
     * @param asynchronous {@code true} if verb processing should be asynchronous
     */
    public CustomResourceDefinitionSpec(boolean global, String apiVersion, String kind, List<String> aliases, List<String> verbs, List<CustomResourceAdvice> advice, boolean asynchronous) {
        this.global = global;
        this.apiVersion = apiVersion;
        this.kind = kind;
        this.aliases = aliases;
        this.verbs = verbs != null ? verbs : List.of("create", "update", "delete", "delete-collection", "get", "list");
        this.advice = advice != null ? advice : List.of();
        this.asynchronous = asynchronous;
    }

    /**
     * Returns whether this resource is cluster-scoped.
     *
     * @return {@code true} if the resource is global (cluster-scoped)
     */
    public boolean isGlobal() {
        return global;
    }

    /**
     * Sets whether this resource is cluster-scoped.
     *
     * @param global {@code true} to make the resource cluster-scoped
     */
    public void setGlobal(boolean global) {
        this.global = global;
    }

    /**
     * Returns the API version for this custom resource kind.
     *
     * @return the API version string
     */
    public String getApiVersion() {
        return apiVersion;
    }

    /**
     * Sets the API version for this custom resource kind.
     *
     * @param apiVersion the API version string to set
     */
    public void setApiVersion(String apiVersion) {
        this.apiVersion = apiVersion;
    }

    /**
     * Returns the kind name.
     *
     * @return the kind string
     */
    public String getKind() {
        return kind;
    }

    /**
     * Sets the kind name.
     *
     * @param kind the kind string to set
     */
    public void setKind(String kind) {
        this.kind = kind;
    }

    /**
     * Returns the list of alias names for this kind.
     *
     * @return the alias list, or {@code null} if not set
     */
    public List<String> getAliases() {
        return aliases;
    }

    /**
     * Sets the list of alias names for this kind.
     *
     * @param aliases the alias list to set
     */
    public void setAliases(List<String> aliases) {
        this.aliases = aliases;
    }

    /**
     * Returns the list of allowed verbs for this resource.
     *
     * @return the verb list
     */
    public List<String> getVerbs() {
        return verbs;
    }

    /**
     * Sets the list of allowed verbs for this resource.
     *
     * @param verbs the verb list to set
     */
    public void setVerbs(List<String> verbs) {
        this.verbs = verbs;
    }

    /**
     * Returns whether verb processing is asynchronous.
     *
     * @return {@code true} if processing is asynchronous
     */
    public boolean isAsynchronous() {
        return asynchronous;
    }

    /**
     * Sets whether verb processing is asynchronous.
     *
     * @param asynchronous {@code true} to enable asynchronous processing
     */
    public void setAsynchronous(boolean asynchronous) {
        this.asynchronous = asynchronous;
    }

    /**
     * Returns the validation schema spec.
     *
     * @return the {@link ResourceSchemaSpec}, or {@code null} if not set
     */
    public ResourceSchemaSpec getSchema() {
        return schema;
    }

    /**
     * Sets the validation schema spec.
     *
     * @param schema the {@link ResourceSchemaSpec} to set
     */
    public void setSchema(ResourceSchemaSpec schema) {
        this.schema = schema;
    }

    /**
     * Returns the list of advice intercepts.
     *
     * @return the list of {@link CustomResourceAdvice} instances
     */
    public List<CustomResourceAdvice> getAdvice() {
        return advice;
    }

    /**
     * Sets the list of advice intercepts.
     *
     * @param advice the list of {@link CustomResourceAdvice} instances to set
     */
    public void setAdvice(List<CustomResourceAdvice> advice) {
        this.advice = advice;
    }

    @Override
    public String toString() {
        return "CustomResourceDefinitionSpec{" +
                "global=" + global +
                ", apiVersion='" + apiVersion + '\'' +
                ", kind='" + kind + '\'' +
                ", aliases=" + aliases +
                ", verbs=" + verbs +
                ", advice=" + advice +
                ", asynchronous=" + asynchronous +
                ", schema=" + schema +
                '}';
    }
}
