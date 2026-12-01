package org.chthonios.iac.service.controller.operator;

import org.chthonios.iac.model.core.Resource;

/**
 * Operator interface for applying the list-phase transformation to a resource.
 *
 * @since 1.0.0
 */
public interface ListResourceOperator {
    /**
     * Applies the list-phase transformation to the given resource.
     *
     * @param resource the resource to list-transform
     * @return the list-transformed resource
     * @throws Exception if the list operation fails
     */
    Resource list(Resource resource) throws Exception;
}
