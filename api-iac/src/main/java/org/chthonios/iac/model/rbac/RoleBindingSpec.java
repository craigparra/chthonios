package org.chthonios.iac.model.rbac;

import org.chthonios.iac.model.core.ResourceRef;

import java.util.List;

/**
 * Spec for a {@link RoleBinding} resource, listing the subject references (users or groups)
 * that receive the permissions granted by the referenced role.
 *
 * @since 1.0.0
 */
public class RoleBindingSpec {

    /** The list of subjects (users or groups) to whom the role is bound. */
    List<ResourceRef> subjects;
    /** Reference to the {@link Role} whose permissions are granted. */
    ResourceRef roleRef;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public RoleBindingSpec() {
    }

    /**
     * Constructs a {@code RoleBindingSpec} with the given subjects and role reference.
     *
     * @param subjects the list of subject references
     * @param roleRef  reference to the role being bound
     */
    public RoleBindingSpec(List<ResourceRef> subjects, ResourceRef roleRef) {
        this.subjects = subjects;
        this.roleRef = roleRef;
    }

    /**
     * Returns the list of subject references.
     *
     * @return the list of {@link ResourceRef} instances identifying the subjects
     */
    public List<ResourceRef> getSubjects() {
        return subjects;
    }

    /**
     * Sets the list of subject references.
     *
     * @param subjects the list of {@link ResourceRef} instances to set
     */
    public void setSubjects(List<ResourceRef> subjects) {
        this.subjects = subjects;
    }

    /**
     * Returns the role reference.
     *
     * @return the {@link ResourceRef} pointing to the bound role
     */
    public ResourceRef getRoleRef() {
        return roleRef;
    }

    /**
     * Sets the role reference.
     *
     * @param roleRef the {@link ResourceRef} to set
     */
    public void setRoleRef(ResourceRef roleRef) {
        this.roleRef = roleRef;
    }

    /** Only IAM principals and IAC cryptographs can grant access through a binding. */
    public static boolean validSubject(ResourceRef subject) {
        if (subject == null || subject.getName() == null || subject.getName().isBlank()) return false;
        return switch (subject.getKind()) {
            case "User", "Group" -> "rbac.chthonios.org".equals(subject.getApiGroup());
            case "Cryptograph" -> "iac.chthonios.org".equals(subject.getApiGroup());
            case null, default -> false;
        };
    }

    @Override
    public String toString() {
        return "RoleBindingSpec{" +
                "subjects=" + subjects +
                ", roleRef=" + roleRef +
                '}';
    }
}
