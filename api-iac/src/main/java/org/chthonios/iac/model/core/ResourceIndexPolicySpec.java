package org.chthonios.iac.model.core;

import java.util.List;

/**
 * Spec for a {@link ResourceIndexPolicy}, listing the individual index items that define
 * how resource fields are mapped to database index columns.
 *
 * @since 1.0.0
 */
public class ResourceIndexPolicySpec {

    /**
     * The API version of the kind this policy indexes (the kind is the policy's name, or the name without the
     * {@code <apiVersion-with-dashes>-} prefix). Optional: {@code null} means {@code iac.chthonios.org/v1}, and a
     * policy named after a bare kind with no apiVersion also applies to that kind in other API versions that
     * have no policy of their own.
     */
    private String apiVersion;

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
     * Returns the API version of the kind this policy indexes.
     *
     * @return the API version, or {@code null} for the default ({@code iac.chthonios.org/v1})
     */
    public String getApiVersion() {
        return apiVersion;
    }

    /**
     * Sets the API version of the kind this policy indexes.
     *
     * @param apiVersion the API version, or {@code null} for the default ({@code iac.chthonios.org/v1})
     */
    public void setApiVersion(String apiVersion) {
        this.apiVersion = apiVersion;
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
                "apiVersion='" + apiVersion + '\'' +
                ", items=" + items +
                '}';
    }
}
