package org.chthonios.iac.model.core;

/**
 * IAC resource representing a dynamic Camel route definition. A {@code Route} resource wraps a
 * {@link RouteSpec} that describes the route by its DSL type and definition payload, allowing
 * routes to be stored and managed as first-class resources.
 *
 * @since 1.0.0
 */
public class Route extends Resource {

    /** Spec containing the route DSL type and definition. */
    protected RouteSpec spec;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public Route() {
    }

    /**
     * Constructs a {@code Route} with the given metadata and spec.
     *
     * @param metadata the resource metadata
     * @param spec     the route spec
     */
    public Route(ResourceMetadata metadata, RouteSpec spec) {
        super("iac.chthonios.org/v1", "Route", metadata);
        this.spec = spec;
    }

    /**
     * Returns the route spec.
     *
     * @return the {@link RouteSpec} instance
     */
    @Override
    public RouteSpec getSpec() {
        return spec;
    }

    /**
     * Sets the route spec.
     *
     * @param spec the {@link RouteSpec} to set
     */
    public void setSpec(RouteSpec spec) {
        this.spec = spec;
    }
}
