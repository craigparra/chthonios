package org.chthonios.iac.model.core;

import java.util.HashMap;
import java.util.Map;

/**
 * Configuration model for a document storage backend. A {@code DocumentStore} defines the
 * connection parameters (URL, credentials, bucket, region) and matching rules for routing
 * {@link Document} resources to a specific storage system.
 *
 * @since 1.0.0
 */
public class DocumentStore {

    /** Logical name of this document store. */
    private String name;
    /** Storage backend type (e.g. {@code s3}, {@code http}). */
    private String type;
    /** Glob or regex pattern used to match document paths to this store. */
    private String matchPattern;
    /** Base URL or endpoint of the storage backend. */
    private String url;
    /** Access key or API key for authenticating with the backend. */
    private String key;
    /** Secret or password for authenticating with the backend. */
    private String secret;
    /** The bucket or container name in object-storage backends. */
    private String bucket;
    /** Optional folder prefix within the bucket. */
    private String folder;
    /** AWS or compatible region identifier. */
    private String region;
    /** Maximum permitted document size in bytes; 0 means unlimited. */
    private long maxSize;
    /** Additional HTTP headers to include in backend requests. */
    private Map<String, String> headers = new HashMap<>();
    /** Named text parts used for multipart uploads or templating. */
    private Map<String, String> textParts = new HashMap<>();

    /**
     * Default no-arg constructor for deserialisation.
     */
    public DocumentStore() {
    }

    /**
     * Constructs a {@code DocumentStore} with only a name; all other fields use defaults.
     *
     * @param name the logical name of this store
     */
    public DocumentStore(String name) {
        this.name = name;
    }

    /**
     * Returns the logical name of this store.
     *
     * @return the store name
     */
    public String getName() {
        return name;
    }

    /**
     * Sets the logical name of this store.
     *
     * @param name the store name to set
     */
    public void setName(String name) {
        this.name = name;
    }

    /**
     * Returns the storage backend type.
     *
     * @return the type string (e.g. {@code s3})
     */
    public String getType() {
        return type;
    }

    /**
     * Sets the storage backend type.
     *
     * @param type the type string to set
     */
    public void setType(String type) {
        this.type = type;
    }

    /**
     * Returns the path-matching pattern for routing documents to this store.
     *
     * @return the match pattern string
     */
    public String getMatchPattern() {
        return matchPattern;
    }

    /**
     * Sets the path-matching pattern.
     *
     * @param matchPattern the match pattern string to set
     */
    public void setMatchPattern(String matchPattern) {
        this.matchPattern = matchPattern;
    }

    /**
     * Returns the base URL or endpoint of the storage backend.
     *
     * @return the URL string
     */
    public String getUrl() {
        return url;
    }

    /**
     * Sets the base URL or endpoint of the storage backend.
     *
     * @param url the URL string to set
     */
    public void setUrl(String url) {
        this.url = url;
    }

    /**
     * Returns the access key or API key.
     *
     * @return the key string
     */
    public String getKey() {
        return key;
    }

    /**
     * Sets the access key or API key.
     *
     * @param key the key string to set
     */
    public void setKey(String key) {
        this.key = key;
    }

    /**
     * Returns the secret or password for backend authentication.
     *
     * @return the secret string
     */
    public String getSecret() {
        return secret;
    }

    /**
     * Sets the secret or password for backend authentication.
     *
     * @param secret the secret string to set
     */
    public void setSecret(String secret) {
        this.secret = secret;
    }

    /**
     * Returns the bucket or container name.
     *
     * @return the bucket string
     */
    public String getBucket() {
        return bucket;
    }

    /**
     * Sets the bucket or container name.
     *
     * @param bucket the bucket string to set
     */
    public void setBucket(String bucket) {
        this.bucket = bucket;
    }

    /**
     * Returns the optional folder prefix within the bucket.
     *
     * @return the folder string, or {@code null} if not set
     */
    public String getFolder() {
        return folder;
    }

    /**
     * Sets the optional folder prefix within the bucket.
     *
     * @param folder the folder string to set
     */
    public void setFolder(String folder) {
        this.folder = folder;
    }

    /**
     * Returns the additional HTTP headers to include in backend requests.
     *
     * @return the headers map
     */
    public Map<String, String> getHeaders() {
        return headers;
    }

    /**
     * Sets the additional HTTP headers to include in backend requests.
     *
     * @param headers the headers map to set
     */
    public void setHeaders(Map<String, String> headers) {
        this.headers = headers;
    }

    /**
     * Returns the named text parts for multipart uploads or templating.
     *
     * @return the text parts map
     */
    public Map<String, String> getTextParts() {
        return textParts;
    }

    /**
     * Sets the named text parts for multipart uploads or templating.
     *
     * @param textParts the text parts map to set
     */
    public void setTextParts(Map<String, String> textParts) {
        this.textParts = textParts;
    }

    /**
     * Returns the maximum permitted document size in bytes.
     *
     * @return the maximum size in bytes; 0 means unlimited
     */
    public long getMaxSize() {
        return maxSize;
    }

    /**
     * Sets the maximum permitted document size in bytes.
     *
     * @param maxSize the maximum size in bytes to set
     */
    public void setMaxSize(long maxSize) {
        this.maxSize = maxSize;
    }

    /**
     * Returns the AWS-compatible region identifier.
     *
     * @return the region string, or {@code null} if not set
     */
    public String getRegion() {
        return region;
    }

    /**
     * Sets the AWS-compatible region identifier.
     *
     * @param region the region string to set
     */
    public void setRegion(String region) {
        this.region = region;
    }

    @Override
    public String toString() {
        return "DocumentStore{" +
                "name='" + name + '\'' +
                ", type='" + type + '\'' +
                ", matchPattern='" + matchPattern + '\'' +
                ", url='" + url + '\'' +
                ", bucket='" + bucket + '\'' +
                ", folder='" + folder + '\'' +
                ", headers=" + headers +
                ", textParts=" + textParts +
                ", maxSize=" + maxSize +
                ", region=" + region +
                '}';
    }

    /**
     * Returns a normalised storage path combining namespace and filename under the default bucket.
     *
     * @param namespace the resource namespace
     * @param filename  the file name
     * @return the normalised path string in the form {@code <namespace>/<filename>}
     */
    public static String normalise(String namespace, String filename) {
        return String.format("%s/%s", Namespace.normalise(namespace),filename);
    }

    /**
     * Returns a normalised storage path combining bucket, namespace, and filename.
     *
     * @param bucket    the storage bucket name
     * @param namespace the resource namespace
     * @param filename  the file name
     * @return the normalised path string in the form {@code <bucket>/<namespace>/<filename>}
     */
    public static String normalise(String bucket, String namespace, String filename) {
        return String.format("%s/%s/%s", bucket, Namespace.normalise(namespace),filename);
    }
}
