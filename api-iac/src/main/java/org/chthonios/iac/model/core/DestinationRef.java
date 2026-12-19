package org.chthonios.iac.model.core;

/** A logical destination is always namespace-qualified, including in the default namespace. */
public record DestinationRef(String namespace, String name) {

    // ResourceService looks up existing rows before entering a controller. Match its SQL key
    // on input, but always expose the logical namespace to JSON readers and schema validation.
    /** Copies metadata with the namespace in its stored form. */
    static ResourceMetadata stored(ResourceMetadata metadata) {
        if (metadata == null) return null;
        return new ResourceMetadata(metadata.getName(), Namespace.sqlise(metadata.getNamespace()),
                metadata.getLabels(), metadata.getAnnotations());
    }

    /** Copies metadata with the namespace as clients see it. */
    static ResourceMetadata qualified(ResourceMetadata metadata) {
        if (metadata == null) return null;
        return new ResourceMetadata(metadata.getName(), Namespace.normalise(metadata.getNamespace()),
                metadata.getLabels(), metadata.getAnnotations());
    }
}
