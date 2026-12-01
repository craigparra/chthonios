package org.chthonios.iac.model.core;

/**
 * A typed reference to another IAC resource, capturing the kind, name, and API group of the
 * target resource. Used in policy bindings, role bindings, and other cross-resource references.
 *
 * @since 1.0.0
 */
public class ResourceRef {

    /** The kind of the referenced resource. */
    String kind;
    /** The name of the referenced resource. */
    String name;
    /** The API group of the referenced resource. */
    String apiGroup;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public ResourceRef() {
    }

    /**
     * Constructs a {@code ResourceRef} with the given kind, name, and API group.
     *
     * @param kind     the resource kind
     * @param name     the resource name
     * @param apiGroup the API group
     */
    public ResourceRef(String kind, String name, String apiGroup) {
        this.kind = kind;
        this.name = name;
        this.apiGroup = apiGroup;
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
     * Returns the API group.
     *
     * @return the API group string
     */
    public String getApiGroup() {
        return apiGroup;
    }

    /**
     * Sets the API group.
     *
     * @param apiGroup the API group string to set
     */
    public void setApiGroup(String apiGroup) {
        this.apiGroup = apiGroup;
    }

    @Override
    public String toString() {
        return "ResourceRef{" +
                "kind='" + kind + '\'' +
                ", name='" + name + '\'' +
                ", apiGroup='" + apiGroup + '\'' +
                '}';
    }
}
