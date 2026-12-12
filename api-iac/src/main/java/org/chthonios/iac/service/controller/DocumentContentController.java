package org.chthonios.iac.service.controller;

import org.apache.commons.lang3.StringUtils;
import org.chthonios.iac.model.core.Document;
import org.chthonios.iac.model.core.DocumentSpec;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.service.ResourceRegistry;
import org.chthonios.iac.service.ResourceRepository;
import org.chthonios.iac.service.document.DocumentStore;
import org.chthonios.iac.service.document.DocumentWriter;

/**
 * Decorator controller that keeps the content of a stored {@code Document} when the document is updated.
 *
 * <p>Only an upload, or an update that holds its content inline, changes the content. Any other update, such as
 * applying YAML again, keeps the stored content, whatever location the update gives. Otherwise older YAML would
 * lose the content or bring back content that was replaced. If no content is found, the update can give another
 * location, and what it leaves out is kept, as the store may only be out of reach.</p>
 *
 * <p>When an update with inline content replaces content in a file or MinIO store, the replaced content is not
 * deleted from the store.</p>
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
            var hasContent = hasContent(stored);
            if (hasContent || documentStore.isExternal(stored)) {
                keepContent(stored, document, hasContent);
            }
        }
        return document;
    }

    /** Tells whether a document holds its content in the resource. Uploads to the default store do. */
    private boolean isInline(Document document) {
        return !documentStore.isExternal(document) && document.getSpec() != null && document.getSpec().getData() != null;
    }

    /** Tells whether a document has content. An upload's counts even when its store can't find it at the moment. */
    private boolean hasContent(Document document) throws Exception {
        return documentStore.hasValidLocation(document)
                && ((document.getSpec() != null && document.getSpec().getContentId() != null) || documentStore.exists(document));
    }

    /**
     * Gives a document the content of the stored one, and the content type and encoding if it has none. If the
     * stored content wasn't found, the document keeps the location it gives.
     */
    private static void keepContent(Document stored, Document document, boolean found) {
        // The location includes the namespace and name, which the repository finds in any case.
        document.getMetadata().setNamespace(stored.getMetadata().getNamespace());
        document.getMetadata().setName(stored.getMetadata().getName());

        // A document from before content IDs can have content without a spec.
        var from = stored.getSpec() != null ? stored.getSpec() : new DocumentSpec();
        if (document.getSpec() == null) {
            document.setSpec(new DocumentSpec());
        }
        var to = document.getSpec();
        // The size belongs to the content, so it isn't kept for another location.
        if (found || (to.getSize() == 0 && !givesAnotherLocation(to, from))) {
            to.setSize(from.getSize());
        }
        if (found || to.getStore() == null) {
            to.setStore(from.getStore());
        }
        if (found || to.getPath() == null) {
            to.setPath(from.getPath());
        }
        if (found) {
            to.setContentId(from.getContentId());
            to.setSha256(from.getSha256());
            to.setData(from.getData());
        }
        if (StringUtils.isEmpty(to.getContentType())) {
            to.setContentType(from.getContentType());
        }
        // Inline data can only be read with the encoding it was stored with.
        if (StringUtils.isEmpty(to.getEncoding()) || (found && from.getData() != null)) {
            to.setEncoding(from.getEncoding());
        }
    }

    private static boolean givesAnotherLocation(DocumentSpec to, DocumentSpec from) {
        return (to.getStore() != null && !to.getStore().equals(from.getStore()))
                || (to.getPath() != null && !to.getPath().equals(from.getPath()))
                || (to.getContentId() != null && !to.getContentId().equals(from.getContentId()));
    }
}
