package org.chthonios.iac.model.rbac;

import org.chthonios.iac.model.core.GlobalMetadata;
import org.chthonios.iac.model.core.GlobalResource;

/**
 * IAC RBAC resource representing a user principal. A {@code User} resource is cluster-scoped
 * and carries identity attributes (display name, email, title, department, etc.) as well as
 * the list of groups the user belongs to.
 *
 * @since 1.0.0
 */
public class User extends GlobalResource {

    /** Spec containing the user identity attributes and group memberships. */
    protected UserSpec spec;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public User() {
    }

    /**
     * Constructs a {@code User} with the given metadata and spec.
     *
     * @param metadata the global metadata for this user resource
     * @param spec     the user spec
     */
    public User(GlobalMetadata metadata, UserSpec spec) {
        super("rbac.chthonios.org/v1", "User", metadata);
        this.spec = spec;
    }

    /**
     * Constructs a {@code User} with a custom API version and kind.
     *
     * @param apiVersion the API version string
     * @param kind       the resource kind
     * @param metadata   the global metadata
     * @param spec       the user spec
     */
    public User(String apiVersion, String kind, GlobalMetadata metadata, UserSpec spec) {
        super(apiVersion, kind, metadata);
        this.spec = spec;
    }

    /**
     * Returns the user spec.
     *
     * @return the {@link UserSpec} instance
     */
    @Override
    public UserSpec getSpec() {
        return spec;
    }

    /**
     * Sets the user spec.
     *
     * @param spec the {@link UserSpec} to set
     */
    public void setSpec(UserSpec spec) {
        this.spec = spec;
    }
}
