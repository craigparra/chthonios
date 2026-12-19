package org.chthonios.iac.model.core;

import com.fasterxml.jackson.annotation.JsonGetter;
import com.fasterxml.jackson.annotation.JsonSetter;

/** A named destination that CloudEvents can be published to through a configured connection. */
public class CloudEventDestination extends Resource {
    /** Creates an empty destination for deserialisation. */
    public CloudEventDestination() {}

    /** Creates a destination from its metadata and specification. */
    public CloudEventDestination(ResourceMetadata metadata, CloudEventDestinationSpec spec) {
        super("iac.chthonios.org/v1", "CloudEventDestination", DestinationRef.stored(metadata), spec);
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
    public CloudEventDestinationSpec getSpec() {
        return (CloudEventDestinationSpec) spec;
    }

    @Override
    @JsonSetter("spec")
    public void setSpec(Object spec) {
        this.spec = ResourcePublicationPolicySpec.readSpec(spec, CloudEventDestinationSpec.class);
    }
}
