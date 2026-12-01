package org.chthonios.iac.model.rbac;

import org.chthonios.iac.model.core.Resource;

/**
 * IAC RBAC resource representing a role. A {@code Role} grants a set of resource access rules
 * that can be bound to users or groups via a {@link RoleBinding}.
 *
 * @since 1.0.0
 */
public class Role extends Resource {

    /** Spec listing the resource access rules granted by this role. */
    protected RoleSpec spec;

    /**
     * Returns the role spec.
     *
     * @return the {@link RoleSpec} instance
     */
    @Override
    public RoleSpec getSpec() {
        return spec;
    }

    /**
     * Sets the role spec.
     *
     * @param spec the {@link RoleSpec} to set
     */
    public void setSpec(RoleSpec spec) {
        this.spec = spec;
    }
}
