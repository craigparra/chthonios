package org.chthonios.iac.model.core;

import com.fasterxml.jackson.annotation.JsonSetter;

/** Authored declaration. All operational state lives in private scope tables. */
public final class ResourceScopeBinding extends Resource {
    /** Creates an empty binding for deserialisation. */
    public ResourceScopeBinding() {}

    /** Creates a binding from its metadata and specification. */
    public ResourceScopeBinding(ResourceMetadata metadata, ResourceScopeBindingSpec spec) {
        super("iac.chthonios.org/v1", "ResourceScopeBinding", metadata, spec);
        setMetadata(metadata);
    }

    @Override @JsonSetter("metadata")
    public void setMetadata(ResourceMetadata metadata) {
        this.metadata = metadata;
        if (metadata != null) metadata.setNamespace(Namespace.sqlise(metadata.getNamespace()));
    }

    @Override public ResourceScopeBindingSpec getSpec() { return (ResourceScopeBindingSpec) spec; }

    @Override @JsonSetter("spec")
    public void setSpec(Object value) {
        spec = ResourceScopeSpec.read(value, ResourceScopeBindingSpec.class);
    }
}
