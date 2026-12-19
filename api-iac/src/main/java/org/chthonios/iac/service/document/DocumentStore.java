package org.chthonios.iac.service.document;

import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.service.ResourceRegistry;
import org.chthonios.iac.model.core.Document;
import org.chthonios.iac.model.core.DocumentSpec;
import org.chthonios.iac.model.core.Namespace;
import org.chthonios.iac.model.core.ResourceMetadata;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;

/**
 * Facade for storing and retrieving binary documents attached to IAC resources.
 *
 * <p>Selects the appropriate backing store (MinIO, local file system, or database) based on the
 * document store configuration and the target namespace. Documents exceeding the configured
 * maximum size are rejected with {@link BadRequestException}.</p>
 *
 * @since 1.0.0
 */
@Component
public class DocumentStore {

    private final Map<String, org.chthonios.iac.model.core.DocumentStore> documentStores;
    private final MinioStore minioStore;
    private final FileStore fileStore;
    private final ResourceRegistry resourceRegistry;

    /**
     * Creates a new {@code DocumentStore} facade.
     *
     * @param documentStores  map of store name to document store configuration
     * @param minioStore      MinIO-backed store implementation
     * @param fileStore       local file system store implementation
     * @param resourceRegistry registry used to convert raw objects to typed {@link Document} instances
     */
    public DocumentStore(Map<String, org.chthonios.iac.model.core.DocumentStore> documentStores,
                         MinioStore minioStore,
                         FileStore fileStore,
                         ResourceRegistry resourceRegistry)
    {
        this.documentStores = documentStores;
        this.minioStore = minioStore;
        this.fileStore = fileStore;
        this.resourceRegistry = resourceRegistry;
    }

    /**
     * Stores an uploaded file in the appropriate backing store and returns the {@link Document} resource.
     *
     * <p>A document kept in a file or MinIO store is given a random content ID, which makes its key its
     * own. Every document gets the SHA-256 of its content, as lower-case hex, in its spec.</p>
     *
     * @param file        the multipart upload to store
     * @param namespace   the target namespace
     * @param contentType the MIME content type of the file
     * @param encoding    the requested encoding for database-stored documents ({@code base64} or {@code UTF-8})
     * @return the created {@link Document} resource
     * @throws Exception if the store operation fails or the file exceeds the maximum allowed size
     */
    public Document put (MultipartFile file, String namespace, String contentType, String encoding ) throws Exception {
        var store = getMatchingDocumentStore(namespace);
        getAllowableSize(store,file);
        if (!isExternal(store)) {
            // crdb saves the document locally, no bridge needed
            var bytes = file.getBytes();
            var document = createDocument(file, store, namespace,contentType,encoding, bytes);
            document.getSpec().setSha256(HexFormat.of().formatHex(sha256().digest(bytes)));
            return document;
        }
        // file and minio keep the bytes under a key of their own, return null bytes for crdb resource
        var document = createDocument(file, store, namespace, contentType, encoding, null);
        document.getSpec().setContentId(UUID.randomUUID().toString());
        var hashing = new HashingFile(file, sha256());
        if ("minio".equalsIgnoreCase(store.getType())) {
            minioStore.putDocument(store, hashing, document);
        } else {
            fileStore.writeFile(store, hashing, document);
        }
        document.getSpec().setSha256(hashing.hex());
        return document;
    }

    /**
     * Tells whether the content of a document is kept in its store.
     *
     * @param document the document resource or raw object convertible to {@link Document}
     * @return {@code true} if the content is there; for a document kept in the resource, whether it has data
     * @throws Exception if the check fails
     */
    public boolean exists (Document document) throws Exception {
        var store = getDocumentStore(document);
        return switch (store.getType().toLowerCase()) {
            case "minio" -> minioStore.exists(store, document);
            case "file" -> fileStore.exists(store, document);
            default -> document.getSpec() != null && document.getSpec().getData() != null;
        };
    }

    /**
     * Tells whether the content of a document is kept outside the resource, in a file or MinIO store.
     *
     * @param document the document
     * @return {@code true} for a {@code file} or {@code minio} store
     */
    public boolean isExternal (Document document) {
        return isExternal(getDocumentStore(document));
    }

    /**
     * Tells whether the content of a document can be read where the document says. YAML can give any location.
     *
     * @param document the document
     * @return {@code false} if its location in a file or MinIO store is invalid, so that it has no content there
     */
    public boolean hasValidLocation (Document document) {
        return hasOwnLocation(document) || ("minio".equalsIgnoreCase(getDocumentStore(document).getType())
                ? DocumentLocation.ofOldObject(document) : DocumentLocation.ofOldFile(document)) != null;
    }

    /**
     * Tells whether a document may read its content from the file that belongs to another document. Only a document
     * without a content ID in a file store can, because such a store used to decode names.
     *
     * @param document the document that may read the file
     * @param owner    the document whose file it is
     * @return {@code true} if both may use the same file
     * @throws Exception if the check fails
     */
    boolean readsFileOf (Document document, Document owner) throws Exception {
        return isInFileStore(document) && isInFileStore(owner) && hasOwnLocation(owner)
                && fileStore.readsFileOf(getDocumentStore(document), document, getDocumentStore(owner), owner);
    }

    /** Tells whether the content of a document is kept in a file store. */
    boolean isInFileStore(Document document) {
        return "file".equalsIgnoreCase(getDocumentStore(document).getType());
    }

    /** Tells whether a document's location is one where content can be written and deleted, and not only read. */
    private boolean hasOwnLocation(Document document) {
        try {
            if (isExternal(document)) {
                DocumentLocation.of(document);
            }
            return true;
        } catch (BadRequestException e) {
            return false;
        }
    }

    private static boolean isExternal(org.chthonios.iac.model.core.DocumentStore store) {
        return "minio".equalsIgnoreCase(store.getType()) || "file".equalsIgnoreCase(store.getType());
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** An upload whose stream is hashed as it is read by the store. */
    private static final class HashingFile implements MultipartFile {
        private final MultipartFile file;
        private final MessageDigest digest;

        HashingFile(MultipartFile file, MessageDigest digest) {
            this.file = file;
            this.digest = digest;
        }

        /** Returns the digest of what was read, in hexadecimal. */
        String hex() {
            return HexFormat.of().formatHex(digest.digest());
        }

        @Override public String getName() { return file.getName(); }
        @Override public String getOriginalFilename() { return file.getOriginalFilename(); }
        @Override public String getContentType() { return file.getContentType(); }
        @Override public boolean isEmpty() { return file.isEmpty(); }
        @Override public long getSize() { return file.getSize(); }

        @Override
        public byte[] getBytes() throws IOException {
            try (var in = getInputStream()) {
                return in.readAllBytes();
            }
        }

        @Override
        public InputStream getInputStream() throws IOException {
            digest.reset();
            return new DigestInputStream(file.getInputStream(), digest);
        }

        @Override
        public void transferTo(File dest) throws IOException {
            try (var in = getInputStream()) {
                Files.copy(in, dest.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    /**
     * Retrieves the content of a document resource as an {@link InputStream}.
     *
     * @param object the document resource or raw object convertible to {@link Document}
     * @return an {@link InputStream} over the document content
     * @throws Exception if the retrieval fails
     */
    public InputStream get (Object object) throws Exception {
        var document = getDocument(object);
        var store = getDocumentStore(getDocument(document));
        switch (store.getType().toLowerCase()) {
            case "minio" -> {
                // bridge document from minio, return null InputStream
                return minioStore.getDocument(store, document);

            }
            case "file" -> {
                // bridge document from local filestore, return InputStream
                return fileStore.readFile(store, document);
            }
            default -> {
                // crdb gets the document from resource, no bridge needed
                return getDocumentInputStream(document);
            }
        }
    }

    /**
     * Deletes a document from its backing store. Nothing is deleted if the document's location is invalid, or if
     * its content is only found where older versions put it, as another document may use it.
     *
     * @param object the document resource or raw object convertible to {@link Document}
     * @throws Exception if the deletion fails
     */
    public void delete (Object object) throws Exception {
        var document = getDocument(object);
        if (!hasOwnLocation(document)) {
            return;
        }
        var store = getDocumentStore(getDocument(document));
        switch (store.getType().toLowerCase()) {
            case "minio" -> {
                // bridge document into minio, return null bytes for crdb resource
                minioStore.removeDocument(store, document);
            }
            case "file" -> {
                // bridge document from local filestore
                fileStore.deleteFile(store, document);
            }
            default -> {
                // crdb deletes the document with resource, no bridge needed
            }
        }
    }

    /**
     * Constructs a {@link Document} resource from an uploaded file and store metadata.
     *
     * @param file          the uploaded file
     * @param documentStore the document store configuration used
     * @param namespace     the target namespace
     * @param contentType   the MIME content type
     * @param encoding      the requested encoding for inline data
     * @param data          the raw file bytes, or {@code null} if bridged to external store
     * @return the constructed {@link Document} resource (not yet persisted)
     * @throws Exception if document creation fails
     */
    protected Document createDocument(MultipartFile file, org.chthonios.iac.model.core.DocumentStore documentStore, String namespace, String contentType, String encoding, byte[] data) throws Exception {
        var spec = new DocumentSpec();
        var filename = file.getOriginalFilename();
        var path = "";
        if (filename.contains("/")) {
            path = StringUtils.substringBeforeLast(filename, "/")+"/";
            filename = nameOf(filename);
        }

        var size = file.getSize();
        var document = new Document(new ResourceMetadata(filename, namespace), spec);
        if (data != null) {
            if (StringUtils.isEmpty(encoding) || encoding.equalsIgnoreCase("base64") || encoding.equalsIgnoreCase("b64")) {
                spec.setEncoding("base64");
                spec.setData(Base64.getEncoder().encodeToString(data));
            } else {
                spec.setEncoding("UTF-8");
                spec.setData(new String(data));
            }
        }

        spec.setSize(size);
        spec.setContentType(contentType);
        spec.setStore(documentStore.getName());
        spec.setPath(path);
        return document;
    }

    /**
     * Returns the name of the document resource for an uploaded file: its file name without the path.
     *
     * @param filename the original file name of the upload
     * @return the resource name
     */
    static String nameOf(String filename) {
        return filename.contains("/") ? StringUtils.substringAfterLast(filename, "/") : filename;
    }

    /**
     * Converts the given object to a typed {@link Document} resource via the resource registry.
     *
     * @param document the raw resource object or map
     * @return the typed {@link Document}
     * @throws Exception if conversion fails
     */
    protected Document getDocument(Object document) throws Exception {
        return resourceRegistry.convertResourceType(document);
    }

    /**
     * Returns the document store configuration that matches the namespace of the given document.
     *
     * @param document the document whose namespace is used for store matching
     * @return the matching {@link org.chthonios.iac.model.core.DocumentStore}
     */
    protected org.chthonios.iac.model.core.DocumentStore getMatchingDocumentStore(Document document) {
        return getMatchingDocumentStore(document.metadata.namespace);
    }

    /**
     * Returns the document store configuration whose match pattern matches the given namespace,
     * falling back to the default store.
     *
     * @param namespace the namespace to match
     * @return the matching {@link org.chthonios.iac.model.core.DocumentStore}
     */
    protected org.chthonios.iac.model.core.DocumentStore getMatchingDocumentStore(String namespace) {
        for (org.chthonios.iac.model.core.DocumentStore store : this.documentStores.values()) {
            if (store.getMatchPattern() != null && (Namespace.normalise(namespace)).matches(store.getMatchPattern())) {
                return store;
            }
        }
        return getDocumentStore(namespace);
    }

    /**
     * Returns the document store configuration referenced by the given document's spec store name.
     *
     * @param document the document whose spec references the store name
     * @return the corresponding {@link org.chthonios.iac.model.core.DocumentStore}
     */
    protected org.chthonios.iac.model.core.DocumentStore getDocumentStore(Document document) {
        // A document without a spec (or without a store name) falls back to the store matching its namespace.
        if (document.getSpec() == null || document.getSpec().getStore() == null) {
            return getMatchingDocumentStore(document.getMetadata().getNamespace());
        }
        return getDocumentStore(document.getSpec().getStore());
    }

    /**
     * Returns the document store configuration by name, falling back to the {@code default} store.
     *
     * @param name the store name
     * @return the named store, or the {@code default} store if not found
     */
    protected org.chthonios.iac.model.core.DocumentStore getDocumentStore(String name) {
        var store = this.documentStores.get(name);
        return store != null ? store : this.documentStores.get("default");
    }

    /**
     * Returns the allowable bytes from an uploaded file after validating the document size.
     *
     * @param documentStore the store configuration containing the maximum allowed size
     * @param file          the uploaded file to read
     * @return the file bytes
     * @throws Exception if the file exceeds the maximum size or reading fails
     */
    protected byte[] getAllowableBytes(org.chthonios.iac.model.core.DocumentStore documentStore, MultipartFile file ) throws Exception {
        getAllowableSize(documentStore, file);
        return file.getBytes();
    }

    /**
     * Validates that the uploaded file does not exceed the store's configured maximum size.
     *
     * @param documentStore the store configuration containing the maximum allowed size
     * @param file          the uploaded file to validate
     * @throws BadRequestException if the file size exceeds the maximum
     * @throws Exception           if reading the file metadata fails
     */
    protected void getAllowableSize(org.chthonios.iac.model.core.DocumentStore documentStore, MultipartFile file ) throws Exception {
        if (documentStore.getMaxSize() < file.getSize() ) {
            throw new BadRequestException ( String.format("Document exceeds max size (%s)", documentStore.getMaxSize()));
        }
    }

    /**
     * Reads the inline document content from the resource and returns it as an {@link InputStream},
     * decoding Base64 data if the document encoding is {@code base64}.
     *
     * @param document the document resource containing inline spec data
     * @return an {@link InputStream} over the decoded document bytes
     * @throws Exception if decoding or reading fails
     */
    protected InputStream getDocumentInputStream( Document document ) throws Exception {
        var data = (String) document.spec.data;
        if (StringUtils.isNotEmpty(document.spec.encoding) && "base64".equals(document.spec.encoding)) {
            return new ByteArrayInputStream(Base64.getDecoder().decode(data));
        }
        return new ByteArrayInputStream(data.getBytes(StandardCharsets.UTF_8));
    }
}
