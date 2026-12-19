package org.chthonios.iac.model.core;

import com.fasterxml.jackson.annotation.JsonSetter;

/** Authored declaration. All operational state lives in private scope tables. */
public final class ResourceScopePolicy extends Resource {
    /** Creates an empty policy for deserialisation. */
    public ResourceScopePolicy() {}

    /** Creates a policy from its metadata and specification. */
    public ResourceScopePolicy(ResourceMetadata metadata, ResourceScopePolicySpec spec) {
        super("iac.chthonios.org/v1", "ResourceScopePolicy", metadata, spec);
        setMetadata(metadata);
    }

    @Override @JsonSetter("metadata")
    public void setMetadata(ResourceMetadata metadata) {
        this.metadata = metadata;
        if (metadata != null) metadata.setNamespace(Namespace.sqlise(metadata.getNamespace()));
    }

    @Override public ResourceScopePolicySpec getSpec() { return (ResourceScopePolicySpec) spec; }

    @Override @JsonSetter("spec")
    public void setSpec(Object value) {
        spec = ResourceScopeSpec.read(value, ResourceScopePolicySpec.class);
    }
}
