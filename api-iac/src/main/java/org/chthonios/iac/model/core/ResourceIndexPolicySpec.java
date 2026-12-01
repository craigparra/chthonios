package org.chthonios.iac.model.core;

import java.util.List;

/**
 * Spec for a {@link ResourceIndexPolicy}, listing the individual index items that define
 * how resource fields are mapped to database index columns.
 *
 * @since 1.0.0
 */
public class ResourceIndexPolicySpec {

    /** The ordered list of index policy items. */
    private List<ResourceIndexPolicySpecItem> items;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public ResourceIndexPolicySpec() {
    }

    /**
     * Constructs a {@code ResourceIndexPolicySpec} with the given list of items.
     *
     * @param items the list of {@link ResourceIndexPolicySpecItem} entries
     */
    public ResourceIndexPolicySpec(List<ResourceIndexPolicySpecItem> items) {
        this.items = items;
    }

    /**
     * Returns the list of index policy items.
     *
     * @return the list of {@link ResourceIndexPolicySpecItem} instances
     */
    public List<ResourceIndexPolicySpecItem> getItems() {
        return items;
    }

    /**
     * Sets the list of index policy items.
     *
     * @param items the list of {@link ResourceIndexPolicySpecItem} instances to set
     */
    public void setItems(List<ResourceIndexPolicySpecItem> items) {
        this.items = items;
    }

    @Override
    public String toString() {
        return "ResourceIndexPolicySpec{" +
                "items=" + items +
                '}';
    }
}
