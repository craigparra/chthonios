package org.chthonios.iac.model.core;

import com.fasterxml.jackson.annotation.JsonGetter;
import com.fasterxml.jackson.annotation.JsonSetter;

/** Applies a global publication policy to the resources of one namespace. */
public class ResourcePublicationPolicyBinding extends Resource {
    /** Creates an empty binding for deserialisation. */
    public ResourcePublicationPolicyBinding() {}

    /** Creates a binding from its metadata and specification. */
    public ResourcePublicationPolicyBinding(ResourceMetadata metadata, ResourcePublicationPolicyBindingSpec spec) {
        super("iac.chthonios.org/v1", "ResourcePublicationPolicyBinding", DestinationRef.stored(metadata), spec);
    }

    @Override
    public void setMetadata(ResourceMetadata metadata) {
        super.setMetadata(DestinationRef.stored(metadata));
    }

    /** Returns the metadata with the namespace as clients see it. */
    @JsonGetter("metadata")
    public ResourceMetadata qualifiedMetadata() {
        return DestinationRef.qualified(metadata);
    }

    @Override
    public ResourcePublicationPolicyBindingSpec getSpec() {
        return (ResourcePublicationPolicyBindingSpec) spec;
    }

    @Override
    @JsonSetter("spec")
    public void setSpec(Object spec) {
        this.spec = ResourcePublicationPolicySpec.readSpec(spec, ResourcePublicationPolicyBindingSpec.class);
    }
}
