package org.chthonios.iac.model.rbac;

import org.chthonios.iac.model.core.GlobalMetadata;
import org.chthonios.iac.model.core.GlobalResource;

/**
 * IAC RBAC resource representing a named group of users. A {@code Group} resource is
 * cluster-scoped and lists the user principals that are members of the group.
 *
 * @since 1.0.0
 */
public class Group extends GlobalResource {

    /** Spec containing the list of member user names. */
    protected GroupSpec spec;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public Group() {
    }

    /**
     * Constructs a {@code Group} with the given metadata and spec.
     *
     * @param metadata the global metadata for this group resource
     * @param spec     the group spec containing member user names
     */
    public Group(GlobalMetadata metadata, GroupSpec spec) {
        super("rbac.chthonios.org/v1", "Group", metadata);
        this.spec = spec;
    }

    /**
     * Constructs a {@code Group} with a custom API version and kind.
     *
     * @param apiVersion the API version string
     * @param kind       the resource kind
     * @param metadata   the global metadata
     * @param spec       the group spec
     */
    public Group(String apiVersion, String kind, GlobalMetadata metadata, GroupSpec spec) {
        super(apiVersion, kind, metadata);
        this.spec = spec;
    }

    /**
     * Returns the group spec.
     *
     * @return the {@link GroupSpec} instance
     */
    @Override
    public GroupSpec getSpec() {
        return spec;
    }

    /**
     * Sets the group spec.
     *
     * @param spec the {@link GroupSpec} to set
     */
    public void setSpec(GroupSpec spec) {
        this.spec = spec;
    }
}
