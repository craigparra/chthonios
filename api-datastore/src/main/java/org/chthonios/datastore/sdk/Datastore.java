package org.chthonios.datastore.sdk;

import tools.jackson.core.type.TypeReference;
import org.chthonios.core.sdk.AbstractClient;
import org.chthonios.core.model.RemoteExchange;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Map;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.DATASTORE_QUEUE_URI_SDK;

/**
 * Client side sdk class for the {@link org.chthonios.datastore.bus.DatastoreRoutes}.
 *
 * @since 1.0.0
 */

@Component
public class Datastore extends AbstractClient {

    @Value(DATASTORE_QUEUE_URI_SDK) private String uri;


    @Override
    /**
     * {@inheritDoc}
     */
    protected String getRemoteUri() {
        return this.uri;
    }

    /**
     * Stores a value under the given namespace and key in the datastore.
     *
     * @param namespace  the datastore namespace
     * @param passphrase the passphrase used to authenticate access to the namespace
     * @param salt       the salt for the passphrase digest
     * @param iterations the number of digest iterations
     * @param key        the key under which the value will be stored
     * @param value      the value to store
     * @return a {@link RemoteExchange} whose body is the stored value
     * @throws Exception if the bus call fails or the namespace secret is invalid
     */
    public RemoteExchange<Object> put (String namespace, String passphrase, String salt, String iterations, String key, Object value) throws Exception {

        RemoteExchange<Object> remoteExchange = new RemoteExchange<>(value);
        remoteExchange.setHeader(DATASTORE_NAMESPACE, namespace);
        remoteExchange.setHeader(ENCRYPTION_PASSPHRASE, passphrase);
        remoteExchange.setHeader(ENCRYPTION_SALT, salt);
        remoteExchange.setHeader(ENCRYPTION_ITERATIONS, iterations);
        remoteExchange.setHeader(DATASTORE_KEY, key);
        remoteExchange.setHeader(DATASTORE_OPERATION, DATASTORE_OPERATION_PUT);
        return request(remoteExchange, new RemoteExchange<>(), new TypeReference<>() {
        });
    }

    /**
     * Retrieves the value stored under the given namespace and key.
     *
     * @param namespace  the datastore namespace
     * @param passphrase the passphrase used to authenticate access to the namespace
     * @param salt       the salt for the passphrase digest
     * @param iterations the number of digest iterations
     * @param key        the key whose value will be retrieved
     * @return a {@link RemoteExchange} whose body is the stored value, or an empty string if absent
     * @throws Exception if the bus call fails or the namespace secret is invalid
     */
    public RemoteExchange<Object> get (String namespace, String passphrase, String salt, String iterations, String key) throws Exception {

        RemoteExchange<Object> remoteExchange = new RemoteExchange<Object>();
        remoteExchange.setHeader(DATASTORE_NAMESPACE, namespace);
        remoteExchange.setHeader(ENCRYPTION_PASSPHRASE, passphrase);
        remoteExchange.setHeader(ENCRYPTION_SALT, salt);
        remoteExchange.setHeader(ENCRYPTION_ITERATIONS, iterations);
        remoteExchange.setHeader(DATASTORE_KEY, key);
        remoteExchange.setHeader(DATASTORE_OPERATION, DATASTORE_OPERATION_GET);
        return request(remoteExchange, new RemoteExchange<Object>(), new TypeReference<Object>() {
        });
    }

    /**
     * Removes and returns the value stored under the given namespace and key.
     *
     * @param namespace  the datastore namespace
     * @param passphrase the passphrase used to authenticate access to the namespace
     * @param salt       the salt for the passphrase digest
     * @param iterations the number of digest iterations
     * @param key        the key of the entry to remove
     * @return a {@link RemoteExchange} whose body is the removed value, or an empty string if absent
     * @throws Exception if the bus call fails or the namespace secret is invalid
     */
    public RemoteExchange<String> remove (String namespace, String passphrase, String salt, String iterations, String key) throws Exception {

        RemoteExchange<String> remoteExchange = new RemoteExchange<String>();
        remoteExchange.setHeader(DATASTORE_NAMESPACE, namespace);
        remoteExchange.setHeader(ENCRYPTION_PASSPHRASE, passphrase);
        remoteExchange.setHeader(ENCRYPTION_SALT, salt);
        remoteExchange.setHeader(ENCRYPTION_ITERATIONS, iterations);
        remoteExchange.setHeader(DATASTORE_KEY, key);
        remoteExchange.setHeader(DATASTORE_OPERATION, DATASTORE_OPERATION_REMOVE);
        return request(remoteExchange, new RemoteExchange<String>(), new TypeReference<String>() {
        });
    }

    /**
     * Clears all key-value pairs and sequence state from the given namespace.
     *
     * @param namespace  the datastore namespace to clear
     * @param passphrase the passphrase used to authenticate access to the namespace
     * @param salt       the salt for the passphrase digest
     * @param iterations the number of digest iterations
     * @return a {@link RemoteExchange} with an empty body on success
     * @throws Exception if the bus call fails or the namespace secret is invalid
     */
    public RemoteExchange<String> clear (String namespace, String passphrase, String salt, String iterations) throws Exception {

        RemoteExchange<String> remoteExchange = new RemoteExchange<String>();
        remoteExchange.setHeader(DATASTORE_NAMESPACE, namespace);
        remoteExchange.setHeader(ENCRYPTION_PASSPHRASE, passphrase);
        remoteExchange.setHeader(ENCRYPTION_SALT, salt);
        remoteExchange.setHeader(ENCRYPTION_ITERATIONS, iterations);
        remoteExchange.setHeader(DATASTORE_OPERATION, DATASTORE_OPERATION_CLEAR);
        return request(remoteExchange, new RemoteExchange<String>(), new TypeReference<String>() {
        });
    }

    /**
     * Returns all key-value pairs stored in the given namespace as a {@link java.util.Map}.
     *
     * @param namespace  the datastore namespace to read
     * @param passphrase the passphrase used to authenticate access to the namespace
     * @param salt       the salt for the passphrase digest
     * @param iterations the number of digest iterations
     * @return a {@link RemoteExchange} whose body is a map of all key-value pairs in the namespace
     * @throws Exception if the bus call fails or the namespace secret is invalid
     */
    public RemoteExchange<Map<String,Object>> map (String namespace, String passphrase, String salt, String iterations) throws Exception {

        RemoteExchange<Map<String,String>> remoteExchange = new RemoteExchange<>();
        remoteExchange.setHeader(DATASTORE_NAMESPACE, namespace);
        remoteExchange.setHeader(ENCRYPTION_PASSPHRASE, passphrase);
        remoteExchange.setHeader(ENCRYPTION_SALT, salt);
        remoteExchange.setHeader(ENCRYPTION_ITERATIONS, iterations);
        remoteExchange.setHeader(DATASTORE_OPERATION, DATASTORE_OPERATION_MAP);
        return request(remoteExchange, new RemoteExchange<Map<String,Object>>(), new TypeReference<Map<String,Object>>() {
        });
    }


    /**
     * Returns the next value in the named namespace sequence without a mnemonic prefix.
     * Delegates to {@link #sequence(String, String, String, String, String, String, String)}.
     *
     * @param namespace  the datastore namespace that owns the sequence
     * @param passphrase the passphrase used to authenticate access to the namespace
     * @param salt       the salt for the passphrase digest
     * @param iterations the number of digest iterations
     * @param type       the sequence type: {@code numeric}, {@code base64}, or {@code base48}
     * @return a {@link RemoteExchange} whose body is the next sequence value
     * @throws Exception if the bus call fails or the namespace secret is invalid
     */
    public RemoteExchange<String> sequence (String namespace, String passphrase, String salt, String iterations, String type ) throws Exception {
        return sequence(namespace, passphrase, salt, iterations, type, null, null);
    }

    /**
     * Returns the next value in the named namespace sequence, optionally prefixed with a mnemonic word-pair.
     *
     * @param namespace  the datastore namespace that owns the sequence
     * @param passphrase the passphrase used to authenticate access to the namespace
     * @param salt       the salt for the passphrase digest
     * @param iterations the number of digest iterations
     * @param type       the sequence type: {@code numeric}, {@code base64}, or {@code base48}
     * @param mnemonic   {@code "true"} to prepend a mnemonic word-pair to the result; any other value disables it
     * @param randomise  {@code "true"} to randomise the mnemonic rather than deriving it from the sequence value
     * @return a {@link RemoteExchange} whose body is the next sequence value, optionally prefixed with a mnemonic
     * @throws Exception if the bus call fails or the namespace secret is invalid
     */
    public RemoteExchange<String> sequence (String namespace, String passphrase, String salt, String iterations, String type, String mnemonic, String randomise ) throws Exception {

        RemoteExchange<String> remoteExchange = new RemoteExchange<String>();
        remoteExchange.setHeader(DATASTORE_NAMESPACE, namespace);
        remoteExchange.setHeader(ENCRYPTION_PASSPHRASE, passphrase);
        remoteExchange.setHeader(ENCRYPTION_SALT, salt);
        remoteExchange.setHeader(ENCRYPTION_ITERATIONS, iterations);
        remoteExchange.setHeader(DATASTORE_SEQUENCE_TYPE, type);
        remoteExchange.setHeader(DATASTORE_SEQUENCE_MNEMONIC, mnemonic);
        remoteExchange.setHeader(DATASTORE_SEQUENCE_MNEMONIC_RANDOM, randomise);
        remoteExchange.setHeader(DATASTORE_OPERATION, DATASTORE_OPERATION_SEQUENCE);
        return request(remoteExchange, new RemoteExchange<String>(), new TypeReference<String>() {
        });
    }

    /**
     * Returns a two-word mnemonic, optionally deterministic when a salt is provided.
     *
     * @param salt an optional salt to produce a deterministic mnemonic; when {@code null} the mnemonic
     *             is generated randomly
     * @return a {@link RemoteExchange} whose body is a two-word hyphen-separated mnemonic string
     * @throws Exception if the bus call fails
     */
    public RemoteExchange<String> mnemonic (String salt) throws Exception {
        RemoteExchange<String> remoteExchange = new RemoteExchange<String>();
        remoteExchange.setHeader(DATASTORE_SEQUENCE_MNEMONIC_SALT, salt);
        remoteExchange.setHeader(DATASTORE_OPERATION, DATASTORE_OPERATION_MNEMONIC);
        return request(remoteExchange, new RemoteExchange<String>(), new TypeReference<String>() {
        });
    }


}
