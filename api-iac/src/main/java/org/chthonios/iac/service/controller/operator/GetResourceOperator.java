package org.chthonios.iac.service.controller.operator;

import org.chthonios.iac.model.core.Resource;

/**
 * Operator interface for retrieving a single resource by namespace and name.
 *
 * @since 1.0.0
 */
public interface GetResourceOperator {
    /**
     * Retrieves the resource identified by namespace and name.
     *
     * @param namespace the resource namespace
     * @param name      the resource name
     * @return the retrieved resource
     * @throws Exception if the resource cannot be found or the get operation fails
     */
    Resource get(String namespace, String name) throws Exception;
}
