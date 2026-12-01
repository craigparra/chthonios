package org.chthonios.iac.service.controller.operator;

import org.chthonios.iac.model.core.Resource;

/**
 * Operator interface for deleting a single resource by namespace and name.
 *
 * @since 1.0.0
 */
public interface DeleteResourceOperator {
    /**
     * Deletes the resource identified by namespace and name.
     *
     * @param namespace the resource namespace
     * @param name      the resource name
     * @return the deleted resource
     * @throws Exception if the delete operation fails
     */
    Resource delete(String namespace, String name) throws Exception;
}
