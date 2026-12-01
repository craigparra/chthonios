package org.chthonios.iac.model.core;

import java.util.List;

/**
 * Spec for a {@link ResourceList} resource, holding the ordered list of {@link Resource} items
 * returned by a list operation.
 *
 * @since 1.0.0
 */
public class ResourceListSpec {

    /** The ordered list of resource items. */
    List<Resource> items;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public ResourceListSpec() {
    }

    /**
     * Constructs a {@code ResourceListSpec} with the given items list.
     *
     * @param items the list of {@link Resource} items
     */
    public ResourceListSpec(List<Resource> items) {
        this.items = items;
    }

    /**
     * Returns the list of resource items.
     *
     * @return the items list
     */
    public List<Resource> getItems() {
        return items;
    }

    /**
     * Sets the list of resource items.
     *
     * @param items the items list to set
     */
    public void setItems(List<Resource> items) {
        this.items = items;
    }

    @Override
    public String toString() {
        return "ResourceListSpec{" +
                "items=" + items +
                '}';
    }
}
