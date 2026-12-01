package org.chthonios.core.sdk;

import tools.jackson.core.type.TypeReference;
import org.chthonios.core.model.RemoteExchange;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.*;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.CACHE_QUEUE_URI_SDK;

/**
 * <p>Client side SDK class for api /attachments operationa.</p>
 *
 * <p>This decouples the  module from the modules needing to
 * end message attachments.</p>
 *
 * @since 1.0.0
 */
@Component
public class Attachments extends AbstractClient {

    private static final Logger logger = LoggerFactory.getLogger(Attachments.class);

    @Value(CACHE_QUEUE_URI_SDK) private String uri;

    /**
     * {@inheritDoc}
     *
     * @return The cache queue URI for attachment storage
     */
    @Override
    protected String getRemoteUri() {
        return this.uri;
    }

    /**
     * Adds an attachment to the distributed cache with the specified TTL and no idle timeout.
     *
     * @param id The attachment group identifier, or {@code null} to generate a new UUID
     * @param filename The filename to use as the cache key
     * @param value The attachment content as a byte array
     * @param ttl The time-to-live for the cache entry
     * @return A {@link RemoteExchange} containing the filename as the body
     * @throws Exception If the cache operation fails
     */
    public RemoteExchange<String> add (String id, String filename, byte[] value, String ttl )  throws Exception {
        return add(id, filename, value, ttl, "0");
    }
    /**
     * Adds an attachment to the distributed cache with the specified TTL and idle timeout.
     *
     * @param id The attachment group identifier, or {@code null} to generate a new UUID
     * @param filename The filename to use as the cache key
     * @param content The attachment content as a byte array
     * @param ttl The time-to-live for the cache entry
     * @param idle The idle timeout for the cache entry
     * @return A {@link RemoteExchange} containing the filename as the body
     * @throws Exception If the cache operation fails
     */
    public RemoteExchange<String> add (String id, String filename, byte[] content, String ttl, String idle)  throws Exception {

        RemoteExchange<String> remoteExchange = new RemoteExchange<String>(Base64.getEncoder().encodeToString(content));
        remoteExchange.setHeader(ATTACHMENTS_ID, id != null ? id : UUID.randomUUID().toString());
        remoteExchange.setHeader(CACHE_NAMESPACE, remoteExchange.getHeader(ATTACHMENTS_ID));
        remoteExchange.setHeader(CACHE_KEY, filename);
        remoteExchange.setHeader(CACHE_TTL, ttl);
        remoteExchange.setHeader(CACHE_IDLE, idle);
        remoteExchange.setHeader(CACHE_OPERATION, CACHE_OPERATION_PUT);
        RemoteExchange<String> result = request(remoteExchange, new RemoteExchange<String>(), new TypeReference<String>() {
        });
        result.setHeader(ATTACHMENTS_ID, remoteExchange.getHeader(CACHE_NAMESPACE));
        result.setBody(filename);

        logger.info("Attachment added for {} {} with {} {}", ATTACHMENTS_ID, id, CORRELATION_ID ,result.getHeader(CORRELATION_ID));

        return result;
    }

    /**
     * Removes a single attachment from the distributed cache by filename.
     *
     * @param id The attachment group identifier
     * @param filename The filename of the attachment to remove
     * @return A {@link RemoteExchange} containing the removed filename as the body
     * @throws Exception If the cache operation fails
     */
    public RemoteExchange<String> remove (String id, String filename)  throws Exception {
        RemoteExchange<String> remoteExchange = new RemoteExchange<String>();
        remoteExchange.setHeader(ATTACHMENTS_ID, id);
        remoteExchange.setHeader(CACHE_NAMESPACE, id);
        remoteExchange.setHeader(CACHE_KEY, filename);
        remoteExchange.setHeader(CACHE_OPERATION, CACHE_OPERATION_REMOVE);
        RemoteExchange<String> result = request(remoteExchange, new RemoteExchange<String>(), new TypeReference<String>() {
        });
        result.setBody(filename);
        return result;
    }

    /**
     * Retrieves all attachments for the given identifier from the distributed cache,
     * decoding them from Base64 to byte arrays.
     *
     * @param id The attachment group identifier
     * @return A {@link RemoteExchange} containing a map of filenames to byte array content
     * @throws Exception If the cache operation fails
     */
    public RemoteExchange<Map<String,byte[]>> get (String id)  throws Exception {
        RemoteExchange<Map<String,String>> remoteExchange = new RemoteExchange<>();
        remoteExchange.setHeader(ATTACHMENTS_ID, id);
        remoteExchange.setHeader(CACHE_NAMESPACE, id);
        remoteExchange.setHeader(CACHE_OPERATION, CACHE_OPERATION_MAP);
        RemoteExchange<Map<String,String>> result = request(remoteExchange, new RemoteExchange<Map<String,String>>(), new TypeReference<Map<String,String>>() {
        });

        // transform the cached attachments from base64 to byte[]
        RemoteExchange<Map<String,byte[]>> transformed = new RemoteExchange<>();
        Map<String,byte[]> bytesMap = new HashMap<>();
        for (Object key : result.getBody().keySet().toArray()){
            bytesMap.put((String)key,Base64.getDecoder().decode(result.getBody().get(key).getBytes()));
        }
        transformed.setBody(bytesMap);
        transformed.setHeaders(result.getHeaders());
        return transformed;
    }

    /**
     * Lists the filenames of all attachments stored under the given identifier.
     *
     * @param id The attachment group identifier
     * @return A {@link RemoteExchange} containing a list of filenames
     * @throws Exception If the cache operation fails
     */
    public RemoteExchange<List<String>> list (String id)  throws Exception {
        RemoteExchange<Map<String,String>> remoteExchange = new RemoteExchange<>();
        remoteExchange.setHeader(ATTACHMENTS_ID, id);
        remoteExchange.setHeader(CACHE_NAMESPACE, id);
        remoteExchange.setHeader(CACHE_OPERATION, CACHE_OPERATION_MAP);
        RemoteExchange<Map<String,String>> result = request(remoteExchange, new RemoteExchange<Map<String,String>>(), new TypeReference<Map<String,String>>() {
        });

        // transform the cached attachments from base64 to byte[]
        RemoteExchange<List<String>> transformed = new RemoteExchange<>();
        List<String> filesList = new ArrayList<>();
        for (Object key : result.getBody().keySet().toArray()){
            filesList.add((String)key);
        }
        transformed.setBody(filesList);
        transformed.setHeaders(result.getHeaders());
        return transformed;
    }

    /**
     * Clears all attachments stored under the given identifier from the distributed cache.
     *
     * @param id The attachment group identifier
     * @return A {@link RemoteExchange} confirming the clear operation
     * @throws Exception If the cache operation fails
     */
    public RemoteExchange<String> clear (String id)  throws Exception {
        RemoteExchange<String> remoteExchange = new RemoteExchange<String>();
        remoteExchange.setHeader(ATTACHMENTS_ID, id);
        remoteExchange.setHeader(CACHE_NAMESPACE, id);
        remoteExchange.setHeader(CACHE_OPERATION, CACHE_OPERATION_CLEAR);
        return request(remoteExchange, new RemoteExchange<String>(), new TypeReference<String>() {
        });
    }

}
