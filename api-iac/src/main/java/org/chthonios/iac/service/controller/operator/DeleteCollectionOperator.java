package org.chthonios.iac.service.controller.operator;

import org.chthonios.iac.model.core.Resource;

import java.util.List;

/**
 * Operator interface for deleting a collection of resources by namespace and label selectors.
 *
 * @since 1.0.0
 */
public interface DeleteCollectionOperator {
    /**
     * Deletes all resources in the given namespace matching the provided label selectors.
     *
     * @param namespace      the target namespace
     * @param labelSelectors the label selector expressions
     * @return the list of deleted resources
     * @throws Exception if the delete operation fails
     */
    List<Resource> delete(String namespace, List<String> labelSelectors) throws Exception;
}
