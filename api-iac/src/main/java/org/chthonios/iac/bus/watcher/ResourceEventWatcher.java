package org.chthonios.iac.bus.watcher;

import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.model.core.Resource;

/**
 * Contract for components that react to IAC resource events dispatched from the event bus.
 *
 * <p>Default method implementations throw {@link BadRequestException} indicating that the
 * corresponding verb is not supported. Implementations override only the verbs they handle.</p>
 *
 * @since 1.0.0
 */
public interface ResourceEventWatcher {

    /**
     * Handles a {@code create} event for the given resource.
     *
     * @param resource the resource that was created
     * @return the resource after processing
     * @throws Exception if the create operation fails
     */
    default Resource createResource(Resource resource) throws Exception {
        throw new BadRequestException(String.format("Create not supported for %s/%s", resource.getApiVersion(), resource.getKind()));
    }

    /**
     * Handles an {@code update} event for the given resource.
     *
     * @param resource the resource that was updated
     * @return the resource after processing
     * @throws Exception if the update operation fails
     */
    default Resource updateResource(Resource resource) throws Exception {
        throw new BadRequestException(String.format("Update not supported for %s/%s", resource.getApiVersion(), resource.getKind()));
    }

    /**
     * Handles a {@code get} event for the given resource.
     *
     * @param resource the resource that was retrieved
     * @return the resource after processing
     * @throws Exception if the get operation fails
     */
    default Resource getResource(Resource resource) throws Exception {
        throw new BadRequestException(String.format("Get not supported for %s/%s", resource.getApiVersion(), resource.getKind()));
    }

    /**
     * Handles a {@code patch} event for the given resource.
     *
     * @param resource the resource that was patched
     * @return the resource after processing
     * @throws Exception if the patch operation fails
     */
    default Resource patchResource(Resource resource) throws Exception {
        throw new BadRequestException(String.format("Patch not supported for %s/%s", resource.getApiVersion(), resource.getKind()));
    }

    /**
     * Handles a {@code delete} event for the given resource.
     *
     * @param resource the resource that was deleted
     * @return the resource after processing
     * @throws Exception if the delete operation fails
     */
    default Resource deleteResource(Resource resource) throws Exception {
        throw new BadRequestException(String.format("Delete not supported for %s/%s", resource.getApiVersion(), resource.getKind()));
    }

    /**
     * Handles an {@code execute} event for the given resource and verb.
     *
     * @param resource the resource on which execution was invoked
     * @param verb     the execute verb identifying the operation
     * @return the resource after processing
     * @throws Exception if the execute operation fails
     */
    default Resource executeResource(Resource resource, String verb) throws Exception {
        throw new BadRequestException(String.format("Execute %s not supported for %s/%s", verb,resource.getApiVersion(), resource.getKind()));
    }
}
