package org.chthonios.iac.service.document;

import org.chthonios.iac.model.core.DocumentStore;
import org.chthonios.iac.model.core.Document;
import org.apache.camel.ConsumerTemplate;
import org.apache.camel.ProducerTemplate;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;

/**
 * Local filesystem-backed document store implementation.
 *
 * <p>Uses the Apache Camel file component to write and read documents to/from a configured
 * directory, organised by namespace. The {@link ProducerTemplate} is used for writes and the
 * {@link ConsumerTemplate} for reads and deletes.</p>
 *
 * @since 1.0.0
 */
@Component
public class FileStore {

    private final ProducerTemplate producerTemplate;
    private final ConsumerTemplate consumerTemplate;

    /**
     * Creates a new {@code FileStore}.
     *
     * @param producerTemplate Camel producer template used to write files
     * @param consumerTemplate Camel consumer template used to read and delete files
     */
    public FileStore(ProducerTemplate producerTemplate, ConsumerTemplate consumerTemplate) {
        this.producerTemplate = producerTemplate;
        this.consumerTemplate = consumerTemplate;
    }

    /**
     * Writes an uploaded file to the configured folder for the given namespace.
     *
     * @param store     the document store configuration providing the target folder
     * @param document  the uploaded multipart file
     * @param namespace the namespace used to scope the storage path
     * @throws Exception if the write operation fails
     */
    public void writeFile (DocumentStore store, MultipartFile document, String namespace) throws Exception {
        var filename = document.getOriginalFilename();
        var path = "";
        if (filename.contains("/")) {
            path = StringUtils.substringBeforeLast(filename, "/")+"/";
            filename = StringUtils.substringAfterLast(filename, "/");
        }


        var uri = String.format("file:%s?fileName=%s", DocumentStore.normalise(store.getFolder(),namespace,path), filename);
        producerTemplate.send(uri, exchange -> {
            exchange.getIn().setBody(document.getInputStream());
        });
    }

    /**
     * Reads a document from the local filesystem and returns its content as an {@link InputStream}.
     *
     * @param store    the document store configuration providing the base folder
     * @param document the document resource whose name and namespace identify the file path
     * @return an {@link InputStream} over the file content, or {@code null} if not found
     * @throws Exception if the read operation fails
     */
    public InputStream readFile (DocumentStore store, Document document) throws Exception {
        var uri = String.format("file:%s?fileName=%s&noop=true&idempotent=false", DocumentStore.normalise(store.getFolder(),document.getMetadata().getNamespace(),document.spec.path), document.getMetadata().getName());
        return consumerTemplate.receiveBodyNoWait(uri,InputStream.class);
    }

    /**
     * Deletes a document from the local filesystem.
     *
     * @param store    the document store configuration providing the base folder
     * @param document the document resource whose name and namespace identify the file path
     * @throws Exception if the delete operation fails
     */
    public void deleteFile (DocumentStore store, Document document) throws Exception {
        var uri = String.format("file:%s?fileName=%s&delete=true&idempotent=false", DocumentStore.normalise(store.getFolder(),document.getMetadata().getNamespace(),document.spec.path), document.getMetadata().getName());
        consumerTemplate.receiveBodyNoWait(uri,InputStream.class);
    }
}
