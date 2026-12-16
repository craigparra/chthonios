package org.chthonios.iac.model.core;

import com.fasterxml.jackson.annotation.JsonGetter;
import com.fasterxml.jackson.annotation.JsonSetter;

public class ResourcePublicationPolicyBinding extends Resource {
    public ResourcePublicationPolicyBinding() {}

    public ResourcePublicationPolicyBinding(ResourceMetadata metadata, ResourcePublicationPolicyBindingSpec spec) {
        super("iac.chthonios.org/v1", "ResourcePublicationPolicyBinding", DestinationRef.stored(metadata), spec);
    }

    @Override
    public void setMetadata(ResourceMetadata metadata) {
        super.setMetadata(DestinationRef.stored(metadata));
    }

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
