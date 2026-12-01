package org.chthonios.iac.model.core;

/**
 * IAC resource representing a namespace-scoped alias mapping. An {@code Aliases} resource
 * associates a set of alternative names with a specific API version and kind, allowing resources
 * to be referenced by any of their registered aliases.
 *
 * @since 1.0.0
 */
public class Aliases extends GlobalResource {

    /** Spec describing the alias names for a given API version and kind. */
    public AliasesSpec spec;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public Aliases() {
    }

    /**
     * Constructs an {@code Aliases} resource with the given metadata and spec.
     *
     * @param metadata the global metadata for this resource
     * @param spec     the aliases spec containing the API version, kind, and alias names
     */
    public Aliases(GlobalMetadata metadata, AliasesSpec spec) {
        super("iac.chthonios.org/v1", "Aliases", metadata);
        this.spec = spec;
    }

    /**
     * Constructs an {@code Aliases} resource from a {@link CustomResourceDefinitionSpec},
     * deriving the name and spec from the CRD's API version, kind, and declared aliases.
     *
     * @param crdSpec the CRD spec from which to derive this aliases resource
     */
    public Aliases(CustomResourceDefinitionSpec crdSpec) {
        this(
                new GlobalMetadata(String.format("%s-%s",
                        crdSpec.getApiVersion().replace(".", "-").replace("/", "-"),
                        crdSpec.getKind())),
                new AliasesSpec(crdSpec.getApiVersion(), crdSpec.getKind(), crdSpec.getAliases())
        );
    }

    /**
     * Returns the aliases spec.
     *
     * @return the {@link AliasesSpec} instance
     */
    @Override
    public AliasesSpec getSpec() {
        return spec;
    }

    /**
     * Sets the aliases spec.
     *
     * @param spec the {@link AliasesSpec} to set
     */
    public void setSpec(AliasesSpec spec) {
        this.spec = spec;
    }
}
