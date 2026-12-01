package org.chthonios.iac.model.core;

/**
 * Spec for a {@link Route} resource, capturing the route identifier, the DSL type
 * (e.g. {@code yaml}, {@code xml}), and the opaque route definition payload.
 *
 * @since 1.0.0
 */
public class RouteSpec {

    /** The unique route identifier. */
    private String id;
    /** The DSL type used to express the route definition. */
    private String dsl;
    /** The opaque route definition; type depends on the DSL. */
    private Object definition;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public RouteSpec() {
    }

    /**
     * Constructs a {@code RouteSpec} with the given id, DSL type, and definition.
     *
     * @param id         the route identifier
     * @param dsl        the DSL type
     * @param definition the route definition payload
     */
    public RouteSpec(String id, String dsl, Object definition) {
        this.id = id;
        this.dsl = dsl;
        this.definition = definition;
    }

    /**
     * Returns the route identifier.
     *
     * @return the id string
     */
    public String getId() {
        return id;
    }

    /**
     * Sets the route identifier.
     *
     * @param id the id string to set
     */
    public void setId(String id) {
        this.id = id;
    }

    /**
     * Returns the DSL type.
     *
     * @return the DSL string
     */
    public String getDsl() {
        return dsl;
    }

    /**
     * Sets the DSL type.
     *
     * @param dsl the DSL string to set
     */
    public void setDsl(String dsl) {
        this.dsl = dsl;
    }

    /**
     * Returns the opaque route definition.
     *
     * @return the definition object
     */
    public Object getDefinition() {
        return definition;
    }

    /**
     * Sets the opaque route definition.
     *
     * @param definition the definition object to set
     */
    public void setDefinition(Object definition) {
        this.definition = definition;
    }

    @Override
    public String toString() {
        return "RouteSpec{" +
                "id='" + id + '\'' +
                ", dsl='" + dsl + '\'' +
                ", definition=" + definition +
                '}';
    }
}
