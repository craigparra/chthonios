package org.chthonios.iac.model.core;

import java.util.List;

/**
 * Describes a single versioned path within an {@link ApiGroupSpec}, mapping the API path to
 * the set of resource kinds accessible at that path.
 *
 * @since 1.0.0
 */
public class ApiGroupSpecVersion {

    /** The API path for this version, e.g. {@code /apis/iac.chthonios.org/v1}. */
    String path;
    /** The resources available at this versioned path. */
    List<ApiGroupSpecResource> resources;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public ApiGroupSpecVersion() {
    }

    /**
     * Constructs an {@code ApiGroupSpecVersion} with the given path and resource list.
     *
     * @param path      the API path string
     * @param resources the list of {@link ApiGroupSpecResource} entries at this path
     */
    public ApiGroupSpecVersion(String path, List<ApiGroupSpecResource> resources) {
        this.path = path;
        this.resources = resources;
    }

    /**
     * Returns the API path.
     *
     * @return the path string
     */
    public String getPath() {
        return path;
    }

    /**
     * Sets the API path.
     *
     * @param path the path string to set
     */
    public void setPath(String path) {
        this.path = path;
    }

    /**
     * Returns the list of resources at this versioned path.
     *
     * @return the list of {@link ApiGroupSpecResource} instances
     */
    public List<ApiGroupSpecResource> getResources() {
        return resources;
    }

    /**
     * Sets the list of resources at this versioned path.
     *
     * @param resources the list of {@link ApiGroupSpecResource} instances to set
     */
    public void setResources(List<ApiGroupSpecResource> resources) {
        this.resources = resources;
    }
}
