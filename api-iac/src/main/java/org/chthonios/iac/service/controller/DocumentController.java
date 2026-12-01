package org.chthonios.iac.service.controller;

import org.chthonios.iac.model.core.Document;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.ResourceMetadata;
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

    public DocumentController(ResourceController delegate, DocumentStore documentStore) {
        super(delegate);
        this.documentStore = documentStore;
    }

    @Override
    protected Resource afterDelete(Resource resource, String namespace, String name) throws Exception {
        this.documentStore.delete(new Document(new ResourceMetadata(name,namespace),null));
        return resource;
    }
}
