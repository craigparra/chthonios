package org.chthonios.iac.service.document;

import org.chthonios.core.lang.ResourceNotFoundException;
import org.chthonios.iac.model.core.Document;
import org.chthonios.iac.model.core.DocumentSpec;
import org.chthonios.iac.model.core.Namespace;
import org.chthonios.iac.model.core.ResourceMetadata;
import org.chthonios.iac.service.ResourceRepository;
import org.chthonios.iac.service.repository.DatabaseResourceRepository;
import org.chthonios.iac.service.scope.EffectContract;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import static org.chthonios.core.conf.Properties.IAC_DOCUMENTS_REPLACED_RETENTION;

/**
 * Stores an upload and saves its {@link Document} resource, in an order that never loses a document.
 *
 * <p>The new content is written first, under a key of its own, then the resource is saved. The replaced
 * content is deleted only after a delay, and only if the stored resource doesn't point to it then. If the
 * save fails, the new content is deleted instead, in the same way, and so is the content of a deleted document.
 * When in doubt the content is kept: an unused file is harmless, and a missing one is not.</p>
 *
 * @since 1.0.0
 */
@Component
public class DocumentWriter implements DisposableBean {

    private static final Logger logger = LoggerFactory.getLogger(DocumentWriter.class);
    private static final String API_VERSION = "iac.chthonios.org/v1";
    private static final String KIND = "Document";

    private final DocumentStore documentStore;
    private final ResourceRepository resourceRepository;
    private final Duration retention;
    private final ScheduledExecutorService scheduler;

    /** The content IDs of the uploads whose save is in progress. */
    private final Set<String> writing = ConcurrentHashMap.newKeySet();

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
     * Creates a new {@code DocumentWriter}, which deletes unused content on a daemon thread of its own.
     *
     * @param documentStore      the store for the content
     * @param resourceRepository the repository used to find the stored document. It checks no permissions,
     *                           so a user who may create documents but not read them can still upload
     * @param retention          how long unused content is kept before it is deleted
     */
    @Autowired
    public DocumentWriter(DocumentStore documentStore, ResourceRepository resourceRepository,
                          @Value(IAC_DOCUMENTS_REPLACED_RETENTION) Duration retention) {
        this(documentStore, resourceRepository, retention, Executors.newSingleThreadScheduledExecutor(
                Thread.ofPlatform().name("replaced-documents").daemon().factory()));
    }

    /** Creates a writer with the given scheduler; a seam for tests. */
    DocumentWriter(DocumentStore documentStore, ResourceRepository resourceRepository, Duration retention,
                   ScheduledExecutorService scheduler) {
        this.documentStore = documentStore;
        this.resourceRepository = resourceRepository;
        this.retention = retention;
        this.scheduler = scheduler;
    }

    /**
     * Stores an uploaded file, saves its document resource, and schedules the removal of the content it replaces.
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
        // Multipart content would be written before the resource reaches its controller.
        if (resourceRepository instanceof DatabaseResourceRepository database)
            EffectContract.rejectUnsafe(database.writer());
        var previous = stored(new ResourceMetadata(DocumentStore.nameOf(file.getOriginalFilename()), namespace));
        var document = documentStore.put(file, namespace, contentType, encoding);
        Object result;
        try {
            result = save(document, save);
        } catch (Exception e) {
            // The save may have taken effect before it failed, or still do so if the connection was lost.
            scheduleRemoval(document);
            throw e;
        }
        if (previous != null) {
            scheduleRemoval(previous);
        }
        return result;
    }

    /**
     * Tells whether a document is an upload whose save is in progress on this instance. Only such a document may
     * point a stored one to other content in a file or MinIO store.
     *
     * @param document the document, or a copy of it
     * @return {@code true} during the save; always {@code false} for a document without a content ID, such as
     *         one that holds its content inline
     */
    public boolean isWriting(Document document) {
        var contentId = contentId(document);
        return contentId != null && writing.contains(contentId);
    }

    /**
     * Schedules the removal of the content of a document that was deleted. It is kept if a stored resource points to
     * it after the delay. The delete has succeeded by now, so a failure is only logged.
     *
     * @param deleted the document as it was stored; nothing is removed for {@code null}
     */
    public void removeDeleted(Document deleted) {
        if (deleted != null) {
            scheduleRemoval(deleted);
        }
    }

    /** Stops the scheduler. Pending deletions are dropped, which leaves unused content in the store. */
    @Override
    public void destroy() {
        scheduler.shutdownNow();
    }

    /** Saves the resource of an upload, which counts as being written until the save ends. */
    private Object save(Document document, Save save) throws Exception {
        var contentId = contentId(document);
        if (contentId == null) {
            return save.apply(document);
        }
        writing.add(contentId);
        try {
            return save.apply(document);
        } finally {
            writing.remove(contentId);
        }
    }

    /**
     * Schedules the deletion of content that was replaced, refused or deleted. A failure is only logged, as the
     * outcome of the upload or delete is known by now.
     *
     * <p>A resource is saved more than once per upload, so when two uploads of a document overlap, the last
     * save may point back to content that the other upload replaced. The retention lets those saves finish.</p>
     */
    private void scheduleRemoval(Document document) {
        try {
            if (documentStore.isExternal(document)) {
                var unused = locationOnly(document);
                scheduler.schedule(() -> removeUnused(unused), retention.toMillis(), TimeUnit.MILLISECONDS);
            }
        } catch (Exception e) {
            logNotRemoved(document, e);
        }
    }

    /** Deletes unused content, unless a stored resource points to it. If that can't be checked, it is kept. */
    private void removeUnused(Document unused) {
        try {
            var stored = stored(unused.getMetadata());
            // No resource and a resource without a content ID are different: the second may use the old location.
            var inUse = stored != null && Objects.equals(contentId(stored), contentId(unused));
            if (!inUse && !isShared(unused)) {
                documentStore.delete(unused);
            }
        } catch (Exception e) {
            logNotRemoved(unused, e);
        }
    }

    private static void logNotRemoved(Document unused, Exception cause) {
        var spec = unused.getSpec();
        logger.warn("Could not remove the unused content of document {}/{} with content ID {} from store {}, path {}",
                Namespace.normalise(unused.getMetadata().getNamespace()), unused.getMetadata().getName(),
                contentId(unused), spec == null ? null : spec.getStore(), spec == null ? null : spec.getPath(), cause);
    }

    /** Returns a copy of a document with only what is needed to find its content. */
    private static Document locationOnly(Document document) {
        var spec = new DocumentSpec();
        if (document.getSpec() != null) {
            spec.setStore(document.getSpec().getStore());
            spec.setPath(document.getSpec().getPath());
            spec.setContentId(document.getSpec().getContentId());
        }
        return new Document(new ResourceMetadata(document.getMetadata().getName(), document.getMetadata().getNamespace()), spec);
    }

    /**
     * Tells whether another resource may use the same content. The empty namespace and {@code default} hold
     * separate resources, but both keep their content in the {@code default} folder. Without a content ID, a
     * resource with another name may use the same file, as a file store used to decode names.
     */
    private boolean isShared(Document document) throws Exception {
        var metadata = document.getMetadata();
        var namespaces = List.of(metadata.getNamespace());
        if (Namespace.sqlise(metadata.getNamespace()).isEmpty()) {
            namespaces = List.of("", "default");
            var other = stored(new ResourceMetadata(metadata.getName(), metadata.getNamespace().isEmpty() ? "default" : ""));
            if (other != null && Objects.equals(contentId(other), contentId(document))) {
                return true;
            }
        }
        if (contentId(document) != null || !documentStore.isInFileStore(document)) {
            return false;
        }
        // All names are read at once: with pages, a delete between two of them could hide a document.
        for (var name : resourceRepository.queryResourceNames(API_VERSION, KIND, namespaces)) {
            if (DocumentLocation.mayBeDecodedTo(name.getName(), metadata.getName())) {
                var other = stored(name);
                if (other != null && documentStore.readsFileOf(other, document)) {
                    return true;
                }
            }
        }
        return false;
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
