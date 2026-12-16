package org.chthonios.iac.service.controller;

import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.service.ResourceRepository;

/**
 * Decorator controller that persists resources to the repository before delegating to the inner controller.
 *
 * <p>On create, sets the resource to pending state, assigns a revision and created timestamp, and
 * stores it in the repository before passing to the delegate. On update, increments the revision,
 * stores the resource, then delegates. On delete, delegates first, then removes from the repository.</p>
 *
 * @since 1.0.0
 */
public class StoreAndForwardController extends DelegatingController {

    protected ResourceRepository resourceRepository;

    public StoreAndForwardController() {
    }

    public StoreAndForwardController(ResourceController delegate, ResourceRepository resourceRepository) {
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
        Resource.Annotations.setActive(resource);
        resourceRepository.storeResource(resource, false);
        return resource;
    }

    @Override
    public Resource updateResource(Resource resource) throws Exception {
        var stored = resourceRepository.storeUpdate(beforeUpdate(resource));
        if (!stored.changed()) return stored.resource();
        return afterUpdate(delegate.updateResource(stored.resource()));
    }

    protected Resource afterUpdate(Resource resource) throws Exception {
        Resource.Annotations.revision(resource);
        Resource.Annotations.modified(resource);
        resourceRepository.storeResource(resource, false);
        return resource;
    }

    protected Resource afterGet(String namespace, String name, Resource resource) throws Exception {
        return resource != null ? resourceRepository.storeResource(resource) : resourceRepository.queryResource(this.getApiVersion(), this.getKind(), namespace, name);
    }

    protected void beforeDelete(String namespace, String name) throws Exception {
        var resource = resourceRepository.queryResource(this.getApiVersion(), this.getKind(), namespace, name);
        Resource.Annotations.setTerminating(resource);
        resourceRepository.storeResource(resource, false);
    }

    public Resource deleteResource(String namespace, String name) throws Exception {
        beforeDelete(namespace, name);
        return afterDelete(delegate.deleteResource(namespace, name), namespace, name);
    }

    protected Resource afterDelete(Resource resource, String namespace, String name) throws Exception {
        return resourceRepository.deleteResource(this.getApiVersion(), this.getKind(), namespace, name);
    }
}
