package org.chthonios.iac.model.core;

import java.util.List;

/**
 * Spec for a {@link ResultList} resource, holding the ordered list of arbitrary result objects
 * returned by a query operation.
 *
 * @since 1.0.0
 */
public class ResultListSpec {

    /** The ordered list of result objects. */
    public List<Object> items;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public ResultListSpec() {
    }

    /**
     * Constructs a {@code ResultListSpec} with the given items list.
     *
     * @param items the list of result objects
     */
    public ResultListSpec(List<Object> items) {
        this.items = items;
    }

    /**
     * Returns the list of result objects.
     *
     * @return the items list
     */
    public List<Object> getItems() {
        return items;
    }

    /**
     * Sets the list of result objects.
     *
     * @param items the items list to set
     */
    public void setItems(List<Object> items) {
        this.items = items;
    }

    @Override
    public String toString() {
        return "ResultListSpec{" +
                "items=" + items +
                '}';
    }
}
