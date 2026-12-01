package org.chthonios.iac.service.controller;

import org.chthonios.iac.model.core.Resource;
import org.chthonios.core.lang.BadRequestException;
import org.apache.commons.lang3.StringUtils;

/**
 * Contract for IAC resource lifecycle controllers.
 *
 * <p>Each method has a default implementation that throws {@link BadRequestException},
 * indicating the verb is not supported. Concrete implementations override only the
 * verbs they handle. Controllers are typically composed in a decorator chain via
 * {@link DelegatingController}.</p>
 *
 * @since 1.0.0
 */
public interface ResourceController {

    /**
     * Returns the API version this controller handles.
     *
     * @return the API version string (e.g. {@code iac.chthonios.org/v1})
     */
    String getApiVersion();

    /**
     * Returns the resource kind this controller handles.
     *
     * @return the resource kind string
     */
    String getKind();

    /**
     * Creates the given resource.
     *
     * @param resource the resource to create
     * @return the created resource
     * @throws Exception if creation fails or is not supported
     */
    default Resource createResource(Resource resource) throws Exception {
        throw new BadRequestException(String.format("Create not supported for %s/%s", resource.getApiVersion(), resource.getKind()));
    }

    /**
     * Updates the given resource.
     *
     * @param resource the resource to update
     * @return the updated resource
     * @throws Exception if the update fails or is not supported
     */
    default Resource updateResource(Resource resource) throws Exception {
        throw new BadRequestException(String.format("Update not supported for %s/%s", resource.getApiVersion(), resource.getKind()));
    }

    /**
     * Applies a partial patch to a resource identified by namespace and name.
     *
     * @param namespace the resource namespace
     * @param name      the resource name
     * @param spec      the partial spec to apply
     * @return the patched resource
     * @throws Exception if the patch fails or is not supported
     */
    default Resource patchResource( String namespace, String name, Object spec) throws Exception {
        throw new BadRequestException(String.format("Update not supported for %s/%s", getApiVersion(), getKind()));
    }

    /**
     * Retrieves a resource by namespace and name.
     *
     * @param namespace the resource namespace
     * @param name      the resource name
     * @return the retrieved resource
     * @throws Exception if the resource cannot be found or get is not supported
     */
    default Resource getResource( String namespace, String name) throws Exception {
        throw new BadRequestException(String.format("Get not supported for %s/%s", getApiVersion(), getKind()));
    }

    /**
     * Applies the list-phase transformation to the given resource.
     *
     * @param resource the resource to transform for listing
     * @return the list-transformed resource
     * @throws Exception if list is not supported
     */
    default Resource listResource(Resource resource) throws Exception {
        throw new BadRequestException(String.format("List not supported for %s/%s", getApiVersion(), getKind()));
    }

    /**
     * Deletes a resource by namespace and name.
     *
     * @param namespace the resource namespace
     * @param name      the resource name
     * @return the deleted resource
     * @throws Exception if deletion fails or is not supported
     */
    default Resource deleteResource( String namespace, String name) throws Exception {
        throw new BadRequestException(String.format("Delete not supported for %s/%s", getApiVersion(), getKind()));
    }

    /**
     * Executes a custom verb against a resource identified by namespace and name.
     *
     * @param namespace the resource namespace
     * @param name      the resource name
     * @param verb      the custom verb to execute
     * @param context   the execution context payload
     * @return the execution result
     * @throws Exception if the verb is not supported or execution fails
     */
    default Object execute(String namespace, String name, String verb, Object context) throws Exception {
        var execute = (StringUtils.isEmpty(verb)) ? verb : verb.substring(0, 1).toUpperCase() + verb.substring(1);
        throw new BadRequestException(String.format("%s not supported for %s/%s", execute, getApiVersion(), getKind()));
    }
}
