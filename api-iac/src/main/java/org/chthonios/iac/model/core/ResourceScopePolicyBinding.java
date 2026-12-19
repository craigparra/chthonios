package org.chthonios.iac.model.core;

import com.fasterxml.jackson.annotation.JsonSetter;

/** Authored declaration. All operational state lives in private scope tables. */
public final class ResourceScopePolicyBinding extends Resource {
    /** Creates an empty binding for deserialisation. */
    public ResourceScopePolicyBinding() {}

    /** Creates a binding from its metadata and specification. */
    public ResourceScopePolicyBinding(ResourceMetadata metadata, ResourceScopePolicyBindingSpec spec) {
        super("iac.chthonios.org/v1", "ResourceScopePolicyBinding", metadata, spec);
        setMetadata(metadata);
    }

    @Override @JsonSetter("metadata")
    public void setMetadata(ResourceMetadata metadata) {
        this.metadata = metadata;
        if (metadata != null) metadata.setNamespace(Namespace.sqlise(metadata.getNamespace()));
    }

    @Override public ResourceScopePolicyBindingSpec getSpec() { return (ResourceScopePolicyBindingSpec) spec; }

    @Override @JsonSetter("spec")
    public void setSpec(Object value) {
        spec = ResourceScopeSpec.read(value, ResourceScopePolicyBindingSpec.class);
    }
}
