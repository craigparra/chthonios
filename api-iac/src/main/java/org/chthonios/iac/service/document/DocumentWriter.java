package org.chthonios.iac.service.document;

import org.chthonios.core.lang.ResourceNotFoundException;
import org.chthonios.iac.model.core.Document;
import org.chthonios.iac.model.core.Namespace;
import org.chthonios.iac.model.core.ResourceMetadata;
import org.chthonios.iac.service.ResourceRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.util.Objects;

/**
 * Stores an upload and saves its {@link Document} resource, in an order that never loses a document.
 *
 * <p>The new content is written first, under a key of its own, then the resource is saved, and only
 * then is the replaced content deleted. If the save fails, the new content is deleted instead, unless
 * the stored resource already points to it. When in doubt the content is kept: an unused file is
 * harmless, and a missing one is not.</p>
 *
 * @since 1.0.0
 */
@Component
public class DocumentWriter {

    private static final Logger logger = LoggerFactory.getLogger(DocumentWriter.class);
    private static final String API_VERSION = "iac.chthonios.org/v1";
    private static final String KIND = "Document";

    private final DocumentStore documentStore;
    private final ResourceRepository resourceRepository;

    /** Saves the resource of an uploaded document, which is also where the upload is authorised. */
    @FunctionalInterface
    public interface Save {

        /**
         * Saves the document resource.
         *
         * @param document the document, whose content is already stored
         * @return the result of the save
         * @throws Exception if the save is refused or fails
         */
        Object apply(Document document) throws Exception;
    }

    /**
     * Creates a new {@code DocumentWriter}.
     *
     * @param documentStore      the store for the content
     * @param resourceRepository the repository used to find the stored document. It checks no permissions,
     *                           so a user who may create documents but not read them can still upload
     */
    public DocumentWriter(DocumentStore documentStore, ResourceRepository resourceRepository) {
        this.documentStore = documentStore;
        this.resourceRepository = resourceRepository;
    }

    /**
     * Stores an uploaded file, saves its document resource, and removes the content it replaces.
     *
     * @param file        the multipart upload to store
     * @param namespace   the target namespace
     * @param contentType the MIME content type of the file
     * @param encoding    the requested encoding for documents kept in the resource
     * @param save        saves the document resource
     * @return the result of {@code save}
     * @throws Exception if the content cannot be stored or the save fails; the document stored before
     *                   is then unchanged, unless the save took effect before it failed
     */
    public Object write(MultipartFile file, String namespace, String contentType, String encoding, Save save) throws Exception {
        var previous = stored(new ResourceMetadata(DocumentStore.nameOf(file.getOriginalFilename()), namespace));
        var document = documentStore.put(file, namespace, contentType, encoding);
        Object result;
        try {
            result = save.apply(document);
        } catch (Exception e) {
            discard(document, e);
            throw e;
        }
        if (previous != null) {
            removeReplaced(previous, document);
        }
        return result;
    }

    /** Deletes the content of an upload whose save failed, unless the stored resource points to it. */
    private void discard(Document document, Exception cause) {
        try {
            // The save may have taken effect before it failed. If that can't be checked, the content is kept.
            if (documentStore.isExternal(document)
                    && !Objects.equals(contentId(stored(document.getMetadata())), contentId(document))) {
                documentStore.delete(document);
            }
        } catch (Exception e) {
            cause.addSuppressed(e);
        }
    }

    /** Deletes replaced content. The upload has succeeded by now, so a failure is only logged. */
    private void removeReplaced(Document previous, Document document) {
        try {
            if (documentStore.isExternal(previous)
                    && !Objects.equals(contentId(previous), contentId(document))
                    && !isShared(previous)) {
                documentStore.delete(previous);
            }
        } catch (Exception e) {
            logger.warn("Could not remove the replaced content of document {}/{} with content ID {}",
                    Namespace.normalise(previous.getMetadata().getNamespace()), previous.getMetadata().getName(),
                    contentId(previous), e);
        }
    }

    /**
     * Tells whether another resource may use the same content. The empty namespace and {@code default} hold
     * separate resources, but without a content ID both keep their content in the {@code default} folder.
     */
    private boolean isShared(Document document) throws Exception {
        var metadata = document.getMetadata();
        if (contentId(document) != null || !Namespace.sqlise(metadata.getNamespace()).isEmpty()) {
            return false;
        }
        var other = stored(new ResourceMetadata(metadata.getName(), metadata.getNamespace().isEmpty() ? "default" : ""));
        return other != null && contentId(other) == null;
    }

    /** Returns the stored document with the given namespace and name, or {@code null} if there is none. */
    private Document stored(ResourceMetadata metadata) throws Exception {
        try {
            return (Document) resourceRepository.queryResource(API_VERSION, KIND, metadata.getNamespace(), metadata.getName());
        } catch (ResourceNotFoundException e) {
            return null;
        }
    }

    private static String contentId(Document document) {
        return document == null || document.getSpec() == null ? null : document.getSpec().getContentId();
    }
}
