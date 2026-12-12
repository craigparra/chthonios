package org.chthonios.iac.model.core;

/**
 * Spec for a {@link Document} resource, describing the document's encoding, MIME content type,
 * target store, storage path, byte size, and data payload.
 *
 * @since 1.0.0
 */
public class DocumentSpec {

    /** The encoding of the document data (e.g. {@code base64}, {@code UTF-8}). */
    public String encoding;
    /** The MIME content type of the document (e.g. {@code application/pdf}). */
    public String contentType;
    /** The name of the {@link DocumentStore} where this document resides. */
    public String store;
    /** The storage path within the document store. */
    public String path;
    /** The raw document data; type depends on encoding. */
    public Object data;
    /** The size of the document in bytes. */
    public long size;
    /** The ID of the upload that wrote this document's content; part of its key in a file or MinIO store. */
    public String contentId;
    /** The hex SHA-256 digest of the document's content. */
    public String sha256;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public DocumentSpec() {
    }

    /**
     * Constructs a fully-specified document spec.
     *
     * @param contentType the MIME content type
     * @param encoding    the data encoding
     * @param store       the target document store name
     * @param path        the storage path
     * @param size        the document size in bytes
     * @param data        the raw document data
     */
    public DocumentSpec(String contentType, String encoding, String store, String path, long size, Object data) {
        this.contentType = contentType;
        this.encoding = encoding;
        this.size = size;
        this.store = store;
        this.path = path;
        this.data = data;
        this.store = store;
    }

    /**
     * Returns the data encoding.
     *
     * @return the encoding string
     */
    public String getEncoding() {
        return encoding;
    }

    /**
     * Sets the data encoding.
     *
     * @param encoding the encoding string to set
     */
    public void setEncoding(String encoding) {
        this.encoding = encoding;
    }

    /**
     * Returns the MIME content type.
     *
     * @return the content type string
     */
    public String getContentType() {
        return contentType;
    }

    /**
     * Sets the MIME content type.
     *
     * @param contentType the content type string to set
     */
    public void setContentType(String contentType) {
        this.contentType = contentType;
    }

    /**
     * Returns the document size in bytes.
     *
     * @return the size in bytes
     */
    public long getSize() {
        return size;
    }

    /**
     * Sets the document size in bytes.
     *
     * @param size the size in bytes to set
     */
    public void setSize(long size) {
        this.size = size;
    }

    /**
     * Returns the target document store name.
     *
     * @return the store name
     */
    public String getStore() {
        return store;
    }

    /**
     * Sets the target document store name.
     *
     * @param store the store name to set
     */
    public void setStore(String store) {
        this.store = store;
    }

    /**
     * Returns the storage path within the document store.
     *
     * @return the path string
     */
    public String getPath() {
        return path;
    }

    /**
     * Sets the storage path within the document store.
     *
     * @param path the path string to set
     */
    public void setPath(String path) {
        this.path = path;
    }

    /**
     * Returns the raw document data.
     *
     * @return the data object
     */
    public Object getData() {
        return data;
    }

    /**
     * Sets the raw document data.
     *
     * @param data the data object to set
     */
    public void setData(Object data) {
        this.data = data;
    }

    /**
     * Returns the ID of the upload that wrote the content.
     *
     * @return the content ID, or {@code null} for a document stored at its old location
     */
    public String getContentId() {
        return contentId;
    }

    /**
     * Sets the ID of the upload that wrote the content.
     *
     * @param contentId the content ID to set
     */
    public void setContentId(String contentId) {
        this.contentId = contentId;
    }

    /**
     * Returns the hex SHA-256 digest of the content.
     *
     * @return the digest string
     */
    public String getSha256() {
        return sha256;
    }

    /**
     * Sets the hex SHA-256 digest of the content.
     *
     * @param sha256 the digest string to set
     */
    public void setSha256(String sha256) {
        this.sha256 = sha256;
    }

    @Override
    public String toString() {
        return "DocumentSpec{" +
                "encoding='" + encoding + '\'' +
                ", contentType='" + contentType + '\'' +
                ", size=" + size +
                ", data=" + data +
                ", store=" + store +
                ", path=" + path +
                ", contentId=" + contentId +
                ", sha256=" + sha256 +
                '}';
    }
}
