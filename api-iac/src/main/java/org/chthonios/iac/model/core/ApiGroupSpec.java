package org.chthonios.iac.model.core;

import java.util.List;

/**
 * Spec for an {@link ApiGroup} resource, listing the versioned API paths available within the group.
 *
 * @since 1.0.0
 */
public class ApiGroupSpec {

    /** Ordered list of versioned API paths exposed by this group. */
    List<ApiGroupSpecVersion> versions;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public ApiGroupSpec() {
    }

    /**
     * Constructs an {@code ApiGroupSpec} with the given list of versions.
     *
     * @param versions the list of {@link ApiGroupSpecVersion} entries
     */
    public ApiGroupSpec(List<ApiGroupSpecVersion> versions) {
        this.versions = versions;
    }

    /**
     * Returns the list of API group versions.
     *
     * @return the list of {@link ApiGroupSpecVersion} instances
     */
    public List<ApiGroupSpecVersion> getVersions() {
        return versions;
    }

    /**
     * Sets the list of API group versions.
     *
     * @param versions the list of {@link ApiGroupSpecVersion} instances to set
     */
    public void setVersions(List<ApiGroupSpecVersion> versions) {
        this.versions = versions;
    }
}
