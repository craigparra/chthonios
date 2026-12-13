package org.chthonios.iac.service.document;

import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.model.core.DocumentStore;
import org.chthonios.iac.model.core.Document;
import io.minio.MinioClient;
import io.minio.BucketExistsArgs;
import io.minio.MakeBucketArgs;
import io.minio.PutObjectArgs;
import io.minio.GetObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.StatObjectArgs;
import io.minio.errors.ErrorResponseException;

import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.nio.file.NoSuchFileException;

/**
 * MinIO-backed document store implementation.
 *
 * <p>Provides put, get, delete and exists operations against an S3-compatible MinIO bucket.
 * A new {@link MinioClient} is constructed per operation using the store's endpoint,
 * region, and credentials. The bucket is created automatically on first use if it does
 * not already exist. Each document is kept under the key given by {@link DocumentLocation}.</p>
 *
 * @since 1.0.0
 */
@Component
public class MinioStore {

    /**
     * Builds and returns a {@link MinioClient} configured for the given document store,
     * creating the bucket if it does not yet exist.
     *
     * @param store the document store configuration containing endpoint, region, key, secret, and bucket
     * @return a configured and ready {@link MinioClient}
     * @throws Exception if the client cannot be built or the bucket check/create fails
     */
    public MinioClient getMinioClient(DocumentStore store) throws Exception {
        var mc = MinioClient.builder()
                .endpoint(store.getUrl())
                .region(store.getRegion())
                .credentials(store.getKey(), store.getSecret())
                .build();

        if (!mc.bucketExists(BucketExistsArgs.builder().bucket(store.getBucket()).build())){
            mc.makeBucket(MakeBucketArgs.builder().bucket(store.getBucket()).build());
        }
        return mc;
    }

    /**
     * Uploads a multipart file to the MinIO bucket under the key of the given document.
     *
     * @param store    the document store configuration for the target bucket
     * @param file     the uploaded multipart file
     * @param document the document whose key, with its content ID, is written
     * @throws Exception if the upload fails
     */
    public void putDocument(DocumentStore store, MultipartFile file, Document document) throws Exception {
        var mc = getMinioClient(store);
        try (var in = file.getInputStream()) {
            mc.putObject(PutObjectArgs.builder()
                    .bucket(store.getBucket())
                    .object(DocumentLocation.of(document))
                    .contentType(document.getSpec().getContentType())
                    .stream(in, file.getSize(), -1)
                    .build());
        }
    }

    /**
     * Downloads a document from the MinIO bucket and returns its content as an {@link InputStream}.
     *
     * @param store    the document store configuration for the source bucket
     * @param document the document whose key identifies the object
     * @return an {@link InputStream} over the document content
     * @throws java.nio.file.NoSuchFileException if there is no such object
     * @throws Exception                         if the download fails
     */
    public InputStream getDocument(DocumentStore store, Document document) throws Exception {
        var mc = getMinioClient(store);
        try {
            return mc.getObject(GetObjectArgs.builder()
                    .bucket(store.getBucket())
                    .object(keyToRead(document))
                    .build());
        } catch (ErrorResponseException e) {
            if (isMissing(e)) {
                throw (NoSuchFileException) new NoSuchFileException(document.getMetadata().getName()).initCause(e);
            }
            throw e;
        }
    }

    /**
     * Removes a document from the MinIO bucket. Removing an object that is not there is harmless.
     *
     * @param store    the document store configuration for the target bucket
     * @param document the document whose key identifies the object
     * @throws Exception if the removal fails
     */
    public void removeDocument(DocumentStore store, Document document) throws Exception {
        var mc = getMinioClient(store);
        mc.removeObject(RemoveObjectArgs.builder()
                .bucket(store.getBucket())
                .object(DocumentLocation.of(document))
                .build());
    }

    /**
     * Tells whether the content of a document is in the MinIO bucket.
     *
     * @param store    the document store configuration for the bucket
     * @param document the document whose key identifies the object
     * @return {@code true} if the object exists
     * @throws Exception if the check fails for any reason other than a missing object
     */
    public boolean exists(DocumentStore store, Document document) throws Exception {
        var mc = getMinioClient(store);
        try {
            mc.statObject(StatObjectArgs.builder()
                    .bucket(store.getBucket())
                    .object(keyToRead(document))
                    .build());
            return true;
        } catch (ErrorResponseException e) {
            if (isMissing(e)) {
                return false;
            }
            throw e;
        }
    }

    /** Returns the document's own key, or the one it had before content IDs if its path isn't valid any more. */
    private static String keyToRead(Document document) throws BadRequestException {
        try {
            return DocumentLocation.of(document);
        } catch (BadRequestException e) {
            var old = DocumentLocation.ofOldObject(document);
            if (old == null) {
                throw e;
            }
            return old;
        }
    }

    private static boolean isMissing(ErrorResponseException e) {
        return "NoSuchKey".equals(e.errorResponse().code());
    }

}
