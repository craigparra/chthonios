package org.chthonios.iac.model.rbac;

import org.chthonios.iac.model.core.Resource;

/**
 * IAC RBAC resource representing a role binding. A {@code RoleBinding} grants the access rules
 * defined by a referenced {@link Role} to a set of user or group subjects.
 *
 * @since 1.0.0
 */
public class RoleBinding extends Resource {

    /** Spec listing the subjects and the role reference. */
    protected RoleBindingSpec spec;

    /**
     * Returns the role binding spec.
     *
     * @return the {@link RoleBindingSpec} instance
     */
    @Override
    public RoleBindingSpec getSpec() {
        return spec;
    }

    /**
     * Sets the role binding spec.
     *
     * @param spec the {@link RoleBindingSpec} to set
     */
    public void setSpec(RoleBindingSpec spec) {
        this.spec = spec;
    }
}
