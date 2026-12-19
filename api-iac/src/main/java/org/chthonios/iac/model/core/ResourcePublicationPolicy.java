package org.chthonios.iac.model.core;

import com.fasterxml.jackson.annotation.JsonSetter;
import tools.jackson.databind.exc.MismatchedInputException;

/** A platform-owned ceiling on the changes a namespace may publish. */
public class ResourcePublicationPolicy extends GlobalResource {
    /** Creates an empty policy for deserialisation. */
    public ResourcePublicationPolicy() {}

    /** Creates a policy from its metadata and specification. */
    public ResourcePublicationPolicy(GlobalMetadata metadata, ResourcePublicationPolicySpec spec) {
        super("iac.chthonios.org/v1", "ResourcePublicationPolicy", metadata);
        this.spec = spec;
    }

    @Override
    @JsonSetter("metadata")
    public void setMetadata(ResourceMetadata metadata) {
        if (metadata != null && !metadata.getNamespace().isEmpty()) {
            throw MismatchedInputException.from(null, GlobalMetadata.class, "ResourcePublicationPolicy must be global");
        }
        this.metadata = metadata == null ? null : new GlobalMetadata(metadata.getName(), "",
                metadata.getLabels(), metadata.getAnnotations());
    }

    @Override
    public ResourcePublicationPolicySpec getSpec() {
        return (ResourcePublicationPolicySpec) spec;
    }

    @Override
    @JsonSetter("spec")
    public void setSpec(Object spec) {
        this.spec = ResourcePublicationPolicySpec.readSpec(spec, ResourcePublicationPolicySpec.class);
    }
}
