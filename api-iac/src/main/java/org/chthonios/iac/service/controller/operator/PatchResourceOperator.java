package org.chthonios.iac.service.controller.operator;

import org.chthonios.iac.model.core.Resource;

/**
 * Operator interface for applying a partial patch to a resource.
 *
 * @since 1.0.0
 */
public interface PatchResourceOperator {
    /**
     * Applies the given spec patch to the resource identified by namespace and name.
     *
     * @param namespace the resource namespace
     * @param name      the resource name
     * @param spec      the partial spec to merge
     * @return the patched resource
     * @throws Exception if the patch operation fails
     */
    Resource applyPatch(String namespace, String name, Object spec) throws Exception;
}
