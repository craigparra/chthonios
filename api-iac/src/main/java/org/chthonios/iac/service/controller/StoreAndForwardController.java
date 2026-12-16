package org.chthonios.iac.service.controller;

import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.service.ResourceRepository;
import org.chthonios.iac.service.repository.DatabaseResourceRepository;
import java.util.concurrent.Callable;
import org.chthonios.iac.service.scope.EffectContract;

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

    private Resource attemptInput(Resource resource) {
        return resourceRepository instanceof DatabaseResourceRepository database
                ? database.attemptInput(resource) : resource;
    }

    private <T> T write(String verb, String namespace, String name, boolean execute, Callable<T> work) throws Exception {
        var contract = new EffectContract(this, execute);
        contract.requireDirect(resourceRepository, verb);
        if (resourceRepository instanceof DatabaseResourceRepository database) {
            var writer = database.writer();
            return writer.internal(verb, getApiVersion(), getKind(), namespace, name, () -> {
                // A new transaction may have entered protection since the first check.
                contract.require(writer, getApiVersion(), getKind(), verb);
                return work.call();
            });
        }
        return work.call();
    }

    @Override
    public Resource createResource(Resource resource) throws Exception {
        var metadata = resource.getMetadata();
        return write("create", metadata.getNamespace(), metadata.getName(), false, () -> super.createResource(attemptInput(resource)));
    }

    @Override
    public Object execute(String namespace, String name, String verb, Object context) throws Exception {
        return write(verb, namespace, name, true, () -> super.execute(namespace, name, verb, context));
    }

    protected Resource beforeCreate(Resource resource) throws Exception {
        Resource.Annotations.setPending(resource);
        Resource.Annotations.revision(resource);
        Resource.Annotations.created(resource);
        return resourceRepository.storeResource(resource);
    }

    protected Resource afterCreate(Resource resource) throws Exception {
        Resource.Annotations.setActive(resource);
        return resourceRepository.storeResource(resource, false);
    }

    @Override
    public Resource updateResource(Resource resource) throws Exception {
        var metadata = resource.getMetadata();
        return write("update", metadata.getNamespace(), metadata.getName(), false, () -> {
            var stored = resourceRepository.storeUpdate(beforeUpdate(attemptInput(resource)));
            if (!stored.changed()) return stored.resource();
            return afterUpdate(delegate.updateResource(stored.resource()));
        });
    }

    protected Resource afterUpdate(Resource resource) throws Exception {
        Resource.Annotations.revision(resource);
        Resource.Annotations.modified(resource);
        return resourceRepository.storeResource(resource, false);
    }

    @Override
    public Resource getResource(String namespace, String name) throws Exception {
        new EffectContract(this, false).requireDirect(resourceRepository, "get");
        return super.getResource(namespace, name);
    }

    @Override
    public Resource listResource(Resource resource) throws Exception {
        new EffectContract(this, false).requireDirect(resourceRepository, "list");
        return super.listResource(resource);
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
        return write("delete", namespace, name, false, () -> {
            beforeDelete(namespace, name);
            return afterDelete(delegate.deleteResource(namespace, name), namespace, name);
        });
    }

    protected Resource afterDelete(Resource resource, String namespace, String name) throws Exception {
        return resourceRepository.deleteResource(this.getApiVersion(), this.getKind(), namespace, name);
    }
}
