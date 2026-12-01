package org.chthonios.iac.service.document;

import org.chthonios.iac.model.core.DocumentStore;
import org.chthonios.iac.model.core.Document;
import io.minio.MinioClient;
import io.minio.BucketExistsArgs;
import io.minio.MakeBucketArgs;
import io.minio.PutObjectArgs;
import io.minio.GetObjectArgs;
import io.minio.RemoveObjectArgs;

import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;

/**
 * MinIO-backed document store implementation.
 *
 * <p>Provides put, get, and delete operations against an S3-compatible MinIO bucket.
 * A new {@link MinioClient} is constructed per operation using the store's endpoint,
 * region, and credentials. The bucket is created automatically on first use if it does
 * not already exist.</p>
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
     * Uploads a multipart file to the MinIO bucket under the given namespace path.
     *
     * @param store       the document store configuration for the target bucket
     * @param document    the uploaded multipart file
     * @param namespace   the namespace used to scope the object key path
     * @param contentType the MIME content type of the file
     * @throws Exception if the upload fails
     */
    public void putDocument(DocumentStore store, MultipartFile document, String namespace, String contentType ) throws Exception {
        var mc = getMinioClient(store);
        var args = PutObjectArgs.builder()
                .bucket(store.getBucket())
                .object(DocumentStore.normalise(namespace,document.getOriginalFilename()))
                .contentType(contentType)
                .stream(document.getInputStream(), document.getSize(), -1)
                .build();

        mc.putObject(args);
    }

    /**
     * Downloads a document from the MinIO bucket and returns its content as an {@link InputStream}.
     *
     * @param store    the document store configuration for the source bucket
     * @param document the document resource whose metadata identifies the object key
     * @return an {@link InputStream} over the document content
     * @throws Exception if the download fails
     */
    public InputStream getDocument(DocumentStore store, Document document) throws Exception {
        var mc = getMinioClient(store);

        return mc.getObject(
                GetObjectArgs.builder()
                        .bucket(store.getBucket())
                        .object(DocumentStore.normalise(document.metadata.namespace, document.spec.path+document.metadata.name))
                        .build());
    }

    /**
     * Removes a document from the MinIO bucket.
     *
     * @param store    the document store configuration for the target bucket
     * @param document the document resource whose metadata identifies the object key
     * @throws Exception if the removal fails
     */
    public void removeDocument(DocumentStore store, Document document)  throws Exception {
        var mc = getMinioClient(store);
        var args = RemoveObjectArgs.builder()
                .bucket(store.getBucket())
                .object(DocumentStore.normalise(document.metadata.namespace,document.spec.path+document.metadata.name))
                .build();

        mc.removeObject(args);
    }

}
