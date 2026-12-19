package org.chthonios.iac.model.core;

import com.fasterxml.jackson.annotation.JsonSetter;

/** Authored declaration. All operational state lives in private scope tables. */
public final class ResourceScope extends Resource {
    /** Creates an empty scope for deserialisation. */
    public ResourceScope() {}

    /** Creates a scope from its metadata and specification. */
    public ResourceScope(ResourceMetadata metadata, ResourceScopeSpec spec) {
        super("iac.chthonios.org/v1", "ResourceScope", metadata, spec);
        setMetadata(metadata);
    }

    @Override @JsonSetter("metadata")
    public void setMetadata(ResourceMetadata metadata) {
        this.metadata = metadata;
        if (metadata != null) metadata.setNamespace(Namespace.sqlise(metadata.getNamespace()));
    }

    @Override public ResourceScopeSpec getSpec() { return (ResourceScopeSpec) spec; }

    @Override @JsonSetter("spec")
    public void setSpec(Object value) {
        spec = ResourceScopeSpec.read(value, ResourceScopeSpec.class);
    }
}
