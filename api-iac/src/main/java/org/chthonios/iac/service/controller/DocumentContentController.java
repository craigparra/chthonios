package org.chthonios.iac.service.controller;

import org.chthonios.iac.model.core.Document;
import org.chthonios.iac.model.core.DocumentSpec;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.service.ResourceRegistry;
import org.chthonios.iac.service.ResourceRepository;
import org.chthonios.iac.service.document.DocumentStore;
import org.chthonios.iac.service.document.DocumentWriter;

/**
 * Decorator controller that lets only an upload change where the content of a {@code Document} is kept.
 *
 * <p>Any other update of a document in a file or MinIO store, such as applying its YAML again, keeps the
 * location, hash and size of the stored content, whatever the update says. Otherwise older YAML would lose the
 * content or bring back content that was replaced. An update that holds its content inline is saved as it is.</p>
 *
 * @since 1.0.0
 */
public class DocumentContentController extends DelegatingController {

    private final DocumentStore documentStore;
    private final DocumentWriter documentWriter;
    private final ResourceRepository resourceRepository;
    private final ResourceRegistry resourceRegistry;

    /**
     * Creates a new {@code DocumentContentController}.
     *
     * @param delegate           the controller that saves the document
     * @param documentStore      the store for the content
     * @param documentWriter     the writer that knows which uploads are being saved
     * @param resourceRepository the repository used to find the stored document. It checks no permissions, so
     *                           this controller must come after the one that authorises the update
     * @param resourceRegistry   registry used to convert plain resources to {@link Document}
     */
    public DocumentContentController(ResourceController delegate, DocumentStore documentStore,
                                     DocumentWriter documentWriter, ResourceRepository resourceRepository,
                                     ResourceRegistry resourceRegistry) {
        super(delegate);
        this.documentStore = documentStore;
        this.documentWriter = documentWriter;
        this.resourceRepository = resourceRepository;
        this.resourceRegistry = resourceRegistry;
    }

    @Override
    protected Resource beforeUpdate(Resource resource) throws Exception {
        // Scripts and output transformers can update a document as a plain resource.
        Document document = resource instanceof Document typed ? typed : resourceRegistry.convertResourceType(resource);
        if (!documentWriter.isWriting(document) && !isInline(document)) {
            var stored = (Document) resourceRepository.queryResource(getApiVersion(), getKind(),
                    document.getMetadata().getNamespace(), document.getMetadata().getName());
            if (documentStore.isExternal(stored)) {
                keepContent(stored, document);
            }
        }
        return document;
    }

    /** Tells whether a document holds its content in the resource. Uploads to the default store do. */
    private boolean isInline(Document document) {
        return !documentStore.isExternal(document) && document.getSpec() != null && document.getSpec().getData() != null;
    }

    /** Makes a document point to the content of the stored one. */
    private static void keepContent(Document stored, Document document) {
        // The location includes the namespace and name, which the repository finds in any case.
        document.getMetadata().setNamespace(stored.getMetadata().getNamespace());
        document.getMetadata().setName(stored.getMetadata().getName());

        var from = stored.getSpec() != null ? stored.getSpec() : new DocumentSpec();
        if (document.getSpec() == null) {
            document.setSpec(new DocumentSpec());
        }
        var to = document.getSpec();
        to.setStore(from.getStore());
        to.setPath(from.getPath());
        to.setContentId(from.getContentId());
        to.setSha256(from.getSha256());
        to.setSize(from.getSize());
    }
}
