package org.chthonios.iac.service.controller;

import org.chthonios.iac.model.core.Document;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.ResourceMetadata;
import org.chthonios.iac.service.ResourceRepository;
import org.chthonios.iac.service.document.DocumentStore;

/**
 * Decorator controller for the {@code Document} resource kind.
 *
 * <p>Intercepts create and delete operations to manage the associated binary content in
 * the configured {@link DocumentStore}
 * (MinIO, filesystem, or database). The document content is stored or deleted from the
 * backing store before/after the resource metadata is delegated.</p>
 *
 * @since 1.0.0
 */
public class DocumentController extends DelegatingController {

    private final DocumentStore documentStore;
    private final ResourceRepository resourceRepository;

    public DocumentController(ResourceController delegate, DocumentStore documentStore) {
        this(delegate, documentStore, null);
    }

    public DocumentController(ResourceController delegate, DocumentStore documentStore, ResourceRepository resourceRepository) {
        super(delegate);
        this.documentStore = documentStore;
        this.resourceRepository = resourceRepository;
    }

    /**
     * Deletes the document resource, then its content from the backing store. The stored document is read
     * first, because the backing store needs its spec (store name and path) and the delegate doesn't return it.
     */
    @Override
    public Resource deleteResource(String namespace, String name) throws Exception {
        beforeDelete(namespace, name);
        // Read the stored document while it still exists: the backing store needs its spec (store name and path).
        Resource existing = resourceRepository != null
                ? resourceRepository.queryResource(getApiVersion(), getKind(), namespace, name)
                : getDelegate().getResource(namespace, name);
        Resource deleted = getDelegate().deleteResource(namespace, name);
        this.documentStore.delete(existing != null ? existing
                : deleted != null ? deleted : new Document(new ResourceMetadata(name, namespace), null));
        return afterDelete(deleted, namespace, name);
    }
}
