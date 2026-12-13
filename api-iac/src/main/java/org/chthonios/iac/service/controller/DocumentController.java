package org.chthonios.iac.service.controller;

import org.chthonios.iac.model.core.Document;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.service.document.DocumentWriter;

/**
 * Decorator controller for the {@code Document} resource kind.
 *
 * <p>Removes the content of a deleted document from its file or MinIO store. The resource is deleted first,
 * with its child resources, which can be refused. A document that is not deleted keeps its content.</p>
 *
 * @since 1.0.0
 */
public class DocumentController extends DelegatingController {

    private final DocumentWriter documentWriter;

    /**
     * Creates a new {@code DocumentController}.
     *
     * @param delegate       the controller that deletes the stored document, and returns it as it was stored
     * @param documentWriter the writer that removes content that is no longer used
     */
    public DocumentController(ResourceController delegate, DocumentWriter documentWriter) {
        super(delegate);
        this.documentWriter = documentWriter;
    }

    /** Has the content removed. This can't fail the delete, which has taken effect. */
    @Override
    protected Resource afterDelete(Resource resource, String namespace, String name) throws Exception {
        documentWriter.removeDeleted((Document) resource);
        return resource;
    }
}
