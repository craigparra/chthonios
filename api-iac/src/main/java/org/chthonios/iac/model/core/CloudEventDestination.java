package org.chthonios.iac.model.core;

import com.fasterxml.jackson.annotation.JsonGetter;
import com.fasterxml.jackson.annotation.JsonSetter;

public class CloudEventDestination extends Resource {
    public CloudEventDestination() {}

    public CloudEventDestination(ResourceMetadata metadata, CloudEventDestinationSpec spec) {
        super("iac.chthonios.org/v1", "CloudEventDestination", DestinationRef.stored(metadata), spec);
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
    public CloudEventDestinationSpec getSpec() {
        return (CloudEventDestinationSpec) spec;
    }

    @Override
    @JsonSetter("spec")
    public void setSpec(Object spec) {
        this.spec = ResourcePublicationPolicySpec.readSpec(spec, CloudEventDestinationSpec.class);
    }
}
