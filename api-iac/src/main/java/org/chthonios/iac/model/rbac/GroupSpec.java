package org.chthonios.iac.model.rbac;

import java.util.List;

/**
 * Spec for a {@link Group} resource, listing the user principal names that are members
 * of the group.
 *
 * @since 1.0.0
 */
public class GroupSpec {

    /** The list of user principal names belonging to this group. */
    private List<String> users;

    /**
     * Returns the list of member user principal names.
     *
     * @return the users list
     */
    public List<String> getUsers() {
        return users;
    }

    /**
     * Sets the list of member user principal names.
     *
     * @param users the users list to set
     */
    public void setUsers(List<String> users) {
        this.users = users;
    }

    /**
     * Default no-arg constructor for deserialisation.
     */
    public GroupSpec() {
    }

    /**
     * Constructs a {@code GroupSpec} with the given list of users.
     *
     * @param users the list of member user principal names
     */
    public GroupSpec(List<String> users) {
        this.users = users;
    }

    @Override
    public String toString() {
        return "GroupSpec{" +
                "users=" + users +
                '}';
    }
}
