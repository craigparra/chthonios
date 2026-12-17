package org.chthonios.core.sdk;

import tools.jackson.core.type.TypeReference;
import org.chthonios.core.model.RemoteExchange;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.*;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.CACHE_QUEUE_URI_SDK;

/**
 * Stores reusable attachment groups in the distributed cache. Each file remains
 * available until TTL or idle expiry, explicit removal or a group clear.
 *
 * @since 1.0.0
 */
@Component
public class Attachments extends AbstractClient {

    /** Maximum files in a single attachment read. */
    public static final int MAX_FILES = 32;
    /** Maximum decoded bytes across all files in one read. */
    public static final int MAX_TOTAL_BYTES = 10 * 1024 * 1024;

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
     * Reads the current group without consuming it. Checks the size of the entire
     * Base64 payload before allocating decoded file contents.
     *
     * @param id The attachment group identifier
     * @return The decoded files with the cache reply headers, empty if absent
     * @throws IllegalArgumentException If the group is corrupt or exceeds 32 files or 10 MiB
     * @throws Exception If the cache operation fails
     */
    public RemoteExchange<Map<String, byte[]>> get(String id) throws Exception {
        return get(id, null);
    }

    /**
     * Reads the group as in {@link #get(String)}, propagating the caller's correlation
     * on the cache request when supplied.
     *
     * @param id The attachment group identifier
     * @param correlationId The calling exchange's correlation ID, or null for the SDK default
     * @return The decoded files with the cache reply headers, empty if absent
     * @throws IllegalArgumentException If the group is corrupt or exceeds 32 files or 10 MiB
     * @throws Exception If the cache operation fails
     */
    public RemoteExchange<Map<String, byte[]>> get(String id, String correlationId) throws Exception {
        var result = readGroup(id, correlationId);
        var files = result.getBody();
        if (files.size() > MAX_FILES) throw new IllegalArgumentException("Too many attachments");

        long total = 0;
        for (String encoded : files.values()) {
            // add() writes padded Base64. A final quartet represents one, two or three bytes.
            if (encoded == null || encoded.length() % 4 != 0) {
                throw new IllegalArgumentException("Invalid attachment content");
            }
            int padding = encoded.endsWith("==") ? 2 : encoded.endsWith("=") ? 1 : 0;
            total += encoded.length() / 4L * 3 - padding;
            if (total > MAX_TOTAL_BYTES) throw new IllegalArgumentException("Attachment group too large");
        }

        Map<String, byte[]> decoded = new LinkedHashMap<>();
        files.forEach((name, value) -> decoded.put(name, Base64.getDecoder().decode(value)));
        var response = new RemoteExchange<>(decoded);
        response.setHeaders(result.getHeaders());
        return response;
    }

    /**
     * Lists the filenames of all attachments stored under the given identifier.
     *
     * @param id The attachment group identifier
     * @return A list of filenames with the cache reply headers, empty if absent
     * @throws Exception If the cache operation fails
     */
    public RemoteExchange<List<String>> list(String id) throws Exception {
        var result = readGroup(id, null);
        var response = new RemoteExchange<List<String>>(new ArrayList<>(result.getBody().keySet()));
        response.setHeaders(result.getHeaders());
        return response;
    }

    private RemoteExchange<Map<String, String>> readGroup(String id, String correlationId) throws Exception {
        var query = new RemoteExchange<Map<String, String>>();
        if (correlationId != null) query.setHeader(CORRELATION_ID, correlationId);
        query.setHeader(ATTACHMENTS_ID, id);
        query.setHeader(CACHE_NAMESPACE, id);
        query.setHeader(CACHE_OPERATION, CACHE_OPERATION_MAP);
        RemoteExchange<Map<String, String>> reply = request(query, new RemoteExchange<>(), new TypeReference<>() {});
        if (reply.getBody() == null) reply.setBody(Map.of());
        return reply;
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
