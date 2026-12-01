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
public class AsyncStoreAndForwardController extends DelegatingController {

    protected ResourceRepository resourceRepository;

    public AsyncStoreAndForwardController() {
    }

    public AsyncStoreAndForwardController(ResourceController delegate, ResourceRepository resourceRepository) {
        super(delegate);
        this.resourceRepository = resourceRepository;
    }

    public ResourceRepository getResourceRepository() {
        return resourceRepository;
    }

    public void setResourceRepository(ResourceRepository resourceRepository) {
        this.resourceRepository = resourceRepository;
    }

    protected Resource beforeCreate(Resource resource) throws Exception {
        Resource.Annotations.setPending(resource);
        Resource.Annotations.revision(resource);
        Resource.Annotations.created(resource);
        resourceRepository.storeResource(resource);
        return resource;
    }

    protected Resource afterCreate(Resource resource) throws Exception {
        resourceRepository.storeResource(resource, false);
        return resource;
    }

    protected Resource beforeUpdate(Resource resource) throws Exception {
        resourceRepository.storeResource(resource);
        return resource;
    }

    protected Resource afterUpdate(Resource resource) throws Exception {
        Resource.Annotations.revision(resource);
        Resource.Annotations.modified(resource);
        resourceRepository.storeResource(resource, false);
        return resource;
    }

    protected Resource afterGet(String namespace, String name, Resource resource) throws Exception {
        return resource != null ? resourceRepository.storeResource(resource) : resourceRepository.queryResource(this.getApiVersion(),this.getKind(), namespace,name);
    }

    protected void beforeDelete(String namespace, String name) throws Exception{
        var resource = resourceRepository.queryResource(this.getApiVersion(),this.getKind(), namespace,name);
        Resource.Annotations.setTerminating(resource);
        Resource.Annotations.revision(resource);
        resourceRepository.storeResource(resource, false);
    }

    protected Resource afterDelete( Resource resource, String namespace, String name) throws Exception{
        return resourceRepository.queryResource(this.getApiVersion(),this.getKind(), namespace,name);
    }
}
