package org.chthonios.iac.service.controller;

import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.service.ResourceRepository;

/**
 * Decorator controller that stores resources asynchronously before delegating to the inner controller.
 *
 * <p>Like {@link StoreAndForwardController}, but intended for CRDs with asynchronous processing where
 * the store operation sets pending state before the asynchronous workflow begins.</p>
 *
 * @since 1.0.0
 */
public class AsyncStoreAndForwardController extends StoreAndForwardController {

    public AsyncStoreAndForwardController() {
    }

    public AsyncStoreAndForwardController(ResourceController delegate, ResourceRepository resourceRepository) {
        super(delegate, resourceRepository);
    }

    @Override
    protected Resource afterCreate(Resource resource) throws Exception {
        resourceRepository.storeResource(resource, false);
        return resource;
    }

    @Override
    protected void beforeDelete(String namespace, String name) throws Exception{
        var resource = resourceRepository.queryResource(this.getApiVersion(),this.getKind(), namespace,name);
        Resource.Annotations.setTerminating(resource);
        Resource.Annotations.revision(resource);
        resourceRepository.storeResource(resource, false);
    }

    @Override
    protected Resource afterDelete( Resource resource, String namespace, String name) throws Exception{
        return resourceRepository.queryResource(this.getApiVersion(),this.getKind(), namespace,name);
    }
}
