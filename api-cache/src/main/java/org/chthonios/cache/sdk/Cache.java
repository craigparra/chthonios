package org.chthonios.cache.sdk;

import tools.jackson.core.type.TypeReference;
import com.hazelcast.core.HazelcastInstance;
import com.hazelcast.map.IMap;
import org.chthonios.cache.conf.LoopbackHazelcast;
import org.chthonios.core.bus.Headers;
import org.chthonios.core.sdk.AbstractClient;

import org.chthonios.core.model.RemoteExchange;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.*;

/**
 * Client side SDK class for the {@link org.chthonios.cache.bus.CacheRoutes}.
 *
 * @since 1.0.0
 */
@Component
public class Cache  extends AbstractClient {

    @Value(CACHE_QUEUE_URI_SDK) private String uri;
    @Value(CACHE_TOPIC_URI_LOCAL_INVALIDATE) private String invalidateUri;
    @Value(CACHE_DEFAULT_TTL) private int defaultTTL;
    @Value(CACHE_DEFAULT_IDLE) private int defaultIdle;

    /**
     * Client-side cache, private to this JVM: a single Hazelcast member that never joins another, listening
     * only on loopback on an ephemeral port. Entries are invalidated through the cache's local invalidate
     * topic, not by clustering.
     */
    public static final HazelcastInstance hazelcastInstance = LoopbackHazelcast.newInstance("chthonios-client-cache");

    /**
     * {@inheritDoc}
     */
    @Override
    protected String getRemoteUri() {
        return this.uri;
    }

    /**
     * Puts a value in the named namespace under the given key with the specified
     * time-to-live and zero idle timeout.
     *
     * @param <T>        the type of the value
     * @param namespace  the cache namespace name
     * @param passphrase the passphrase used to secure namespace access
     * @param salt       the salt used to derive the namespace digest
     * @param iterations the number of digest iterations as a string
     * @param key        the cache key
     * @param value      the value to store
     * @param ttl        time-to-live in seconds as a string
     * @return the {@link RemoteExchange} carrying the result
     * @throws Exception if the bus call or serialisation fails
     */
    public <T> RemoteExchange<T> put (String namespace, String passphrase, String salt, String iterations, String key, T value, String ttl)  throws Exception {
        return put(namespace, passphrase, salt, iterations, key, value, ttl, "0", new TypeReference<T>() {}, false);
    }

    /**
     * Puts a value in the named namespace under the given key with explicit TTL, zero
     * idle timeout, and a custom type reference for deserialising the response.
     *
     * @param <T>           the type of the value
     * @param namespace     the cache namespace name
     * @param passphrase    the passphrase used to secure namespace access
     * @param salt          the salt used to derive the namespace digest
     * @param iterations    the number of digest iterations as a string
     * @param key           the cache key
     * @param value         the value to store
     * @param ttl           time-to-live in seconds as a string
     * @param typeReference Jackson type reference for response deserialisation
     * @return the {@link RemoteExchange} carrying the result
     * @throws Exception if the bus call or serialisation fails
     */
    public <T> RemoteExchange<T> put (String namespace, String passphrase, String salt, String iterations, String key, T value, String ttl,  TypeReference<T> typeReference)  throws Exception {
        return put(namespace, passphrase, salt, iterations, key, value, ttl, "0",  typeReference, false);
    }

    /**
     * Puts a value in the named namespace under the given key with explicit TTL and idle
     * timeout.
     *
     * @param <T>        the type of the value
     * @param namespace  the cache namespace name
     * @param passphrase the passphrase used to secure namespace access
     * @param salt       the salt used to derive the namespace digest
     * @param iterations the number of digest iterations as a string
     * @param key        the cache key
     * @param value      the value to store
     * @param ttl        time-to-live in seconds as a string
     * @param idle       max idle time in seconds as a string
     * @return the {@link RemoteExchange} carrying the result
     * @throws Exception if the bus call or serialisation fails
     */
    public <T> RemoteExchange<T> put (String namespace, String passphrase, String salt, String iterations, String key, T value, String ttl, String idle )  throws Exception {
        return put(namespace, passphrase, salt, iterations, key, value, ttl, idle, new TypeReference<T>() {},false);
    }

    /**
     * Puts a value in the named namespace under the given key with explicit TTL, idle
     * timeout, and a custom type reference for deserialising the response.
     *
     * @param <T>           the type of the value
     * @param namespace     the cache namespace name
     * @param passphrase    the passphrase used to secure namespace access
     * @param salt          the salt used to derive the namespace digest
     * @param iterations    the number of digest iterations as a string
     * @param key           the cache key
     * @param value         the value to store
     * @param ttl           time-to-live in seconds as a string
     * @param idle          max idle time in seconds as a string
     * @param typeReference Jackson type reference for response deserialisation
     * @return the {@link RemoteExchange} carrying the result
     * @throws Exception if the bus call or serialisation fails
     */
    public <T> RemoteExchange<T> put (String namespace, String passphrase, String salt, String iterations, String key, T value, String ttl, String idle, TypeReference<T> typeReference )  throws Exception {
        return put(namespace, passphrase, salt, iterations, key, value, ttl, idle, typeReference,false);
    }

    /**
     * Puts a value in the named namespace under the given key with explicit TTL, idle
     * timeout, and optional local Hazelcast caching.
     *
     * @param <T>        the type of the value
     * @param namespace  the cache namespace name
     * @param passphrase the passphrase used to secure namespace access
     * @param salt       the salt used to derive the namespace digest
     * @param iterations the number of digest iterations as a string
     * @param key        the cache key
     * @param value      the value to store
     * @param ttl        time-to-live in seconds as a string
     * @param idle       max idle time in seconds as a string
     * @param cacheLocal {@code true} to also store the value in the local Hazelcast
     *                   instance after the remote put
     * @return the {@link RemoteExchange} carrying the result
     * @throws Exception if the bus call or serialisation fails
     */
    public <T> RemoteExchange<T> put (String namespace, String passphrase, String salt, String iterations, String key, T value, String ttl, String idle, boolean cacheLocal  )  throws Exception {
        return put(namespace, passphrase, salt, iterations, key, value, ttl, idle,  new TypeReference<T>() {},false);
    }

    /**
     * Puts a value in the named namespace under the given key with explicit TTL, zero
     * idle timeout, and optional local Hazelcast caching.
     *
     * @param <T>        the type of the value
     * @param namespace  the cache namespace name
     * @param passphrase the passphrase used to secure namespace access
     * @param salt       the salt used to derive the namespace digest
     * @param iterations the number of digest iterations as a string
     * @param key        the cache key
     * @param value      the value to store
     * @param ttl        time-to-live in seconds as a string
     * @param cacheLocal {@code true} to also store the value in the local Hazelcast
     *                   instance after the remote put
     * @return the {@link RemoteExchange} carrying the result
     * @throws Exception if the bus call or serialisation fails
     */
    public <T> RemoteExchange<T> put (String namespace, String passphrase, String salt, String iterations, String key, T value, String ttl, boolean cacheLocal )  throws Exception {
        return put(namespace, passphrase, salt, iterations, key, value, ttl, "0", new TypeReference<T>() {}, cacheLocal);
    }

    /**
     * Canonical put implementation: stores a value in the named namespace under the given
     * key with explicit TTL, idle timeout, a custom type reference, and optional local
     * Hazelcast caching.
     *
     * <p>When {@code cacheLocal} is {@code true}, the value is also written to the local
     * {@link #hazelcastInstance} map after sending an invalidation event to all cluster
     * members and waiting 500 ms for propagation.</p>
     *
     * @param <T>           the type of the value
     * @param namespace     the cache namespace name
     * @param passphrase    the passphrase used to secure namespace access
     * @param salt          the salt used to derive the namespace digest
     * @param iterations    the number of digest iterations as a string
     * @param key           the cache key
     * @param value         the value to store
     * @param ttl           time-to-live in seconds as a string
     * @param idle          max idle time in seconds as a string
     * @param typeReference Jackson type reference for response deserialisation
     * @param cacheLocal    {@code true} to also store the value in the local Hazelcast
     *                      instance after the remote put
     * @return the {@link RemoteExchange} carrying the result from the remote bus
     * @throws Exception if the bus call, invalidation, or serialisation fails
     */
    public <T> RemoteExchange<T> put (String namespace, String passphrase, String salt, String iterations, String key, T value, String ttl, String idle, TypeReference<T> typeReference, boolean cacheLocal)  throws Exception {
        RemoteExchange<T> remoteExchange = new RemoteExchange<T>(value);
        remoteExchange.setHeader(Headers.CACHE_NAMESPACE, namespace);
        remoteExchange.setHeader(ENCRYPTION_PASSPHRASE, passphrase);
        remoteExchange.setHeader(ENCRYPTION_SALT, salt);
        remoteExchange.setHeader(ENCRYPTION_ITERATIONS, iterations);
        remoteExchange.setHeader(CACHE_KEY, key);
        remoteExchange.setHeader(CACHE_TTL, ttl);
        remoteExchange.setHeader(CACHE_IDLE, idle);
        remoteExchange.setHeader(CACHE_OPERATION, CACHE_OPERATION_PUT);
        var result = request(remoteExchange, new RemoteExchange<T>(), new TypeReference<T>() {
        });

        if (cacheLocal) {
            IMap<String,Object> map = hazelcastInstance.getMap(namespace);
            var headers = Map.of(Headers.CACHE_NAMESPACE, (Object) namespace, CACHE_KEY, (Object)key);
            this.getProducer().sendBodyAndHeaders(invalidateUri, null, headers);
            Thread.sleep(500);

            String ttlValue = StringUtils.defaultIfEmpty(ttl, defaultTTL + "");
            String idleValue = StringUtils.defaultIfEmpty(ttl, defaultIdle + "");
            map.put(key, remoteExchange.getBody(), Long.parseLong(ttlValue), TimeUnit.SECONDS, Long.parseLong(idleValue),TimeUnit.SECONDS);
        }
        return result;
    }

    /**
     * Gets a value by key from the named namespace.
     *
     * @param <T>        the expected type of the returned value
     * @param namespace  the cache namespace name
     * @param passphrase the passphrase used to secure namespace access
     * @param salt       the salt used to derive the namespace digest
     * @param iterations the number of digest iterations as a string
     * @param key        the cache key to look up
     * @return a {@link RemoteExchange} containing the deserialized value
     * @throws Exception if the bus call or deserialisation fails
     */
    public <T> RemoteExchange<T> get (String namespace, String passphrase, String salt, String iterations, String key) throws Exception {
        return get(namespace,passphrase,salt,iterations,key,new TypeReference<T>() {},false);
    }

    /**
     * Gets a value by key from the named namespace using a custom type reference for
     * deserialisation.
     *
     * @param <T>           the expected type of the returned value
     * @param namespace     the cache namespace name
     * @param passphrase    the passphrase used to secure namespace access
     * @param salt          the salt used to derive the namespace digest
     * @param iterations    the number of digest iterations as a string
     * @param key           the cache key to look up
     * @param typeReference Jackson type reference for response deserialisation
     * @return a {@link RemoteExchange} containing the deserialized value
     * @throws Exception if the bus call or deserialisation fails
     */
    public <T> RemoteExchange<T> get (String namespace, String passphrase, String salt, String iterations, String key, TypeReference<T> typeReference) throws Exception {
        return get(namespace,passphrase,salt,iterations,key, typeReference,false);
    }

    /**
     * Canonical get-by-key implementation: retrieves a value from the named namespace
     * with optional local Hazelcast cache lookup.
     *
     * <p>When {@code cacheLocal} is {@code true}, the local {@link #hazelcastInstance}
     * map is checked first; a local hit avoids the remote bus call.</p>
     *
     * @param <T>           the expected type of the returned value
     * @param namespace     the cache namespace name
     * @param passphrase    the passphrase used to secure namespace access
     * @param salt          the salt used to derive the namespace digest
     * @param iterations    the number of digest iterations as a string
     * @param key           the cache key to look up
     * @param typeReference Jackson type reference for response deserialisation
     * @param cacheLocal    {@code true} to check the local Hazelcast map before the
     *                      remote call
     * @return a {@link RemoteExchange} containing the deserialized value
     * @throws Exception if the bus call or deserialisation fails
     */
    public <T> RemoteExchange<T> get (String namespace, String passphrase, String salt, String iterations, String key, TypeReference<T> typeReference, boolean cacheLocal)  throws Exception {
        T result = null;


        RemoteExchange<String> remoteExchange = new RemoteExchange<String>();
        remoteExchange.setHeader(Headers.CACHE_NAMESPACE, namespace);
        remoteExchange.setHeader(ENCRYPTION_PASSPHRASE, passphrase);
        remoteExchange.setHeader(ENCRYPTION_SALT, salt);
        remoteExchange.setHeader(ENCRYPTION_ITERATIONS, iterations);
        remoteExchange.setHeader(CACHE_KEY, key);
        remoteExchange.setHeader(CACHE_OPERATION, CACHE_OPERATION_GET);

        if (cacheLocal) {
            IMap<String,Object> map = hazelcastInstance.getMap(namespace);
            result = (T) map.get(key);
            if (result != null) {
                var out = new RemoteExchange<T>(result);
                out.setHeader(Headers.CACHE_NAMESPACE, namespace);
                out.setHeader(CACHE_KEY, key);
                out.setHeader(CACHE_OPERATION, CACHE_OPERATION_GET);
                return out;
            }
        }

        return request(remoteExchange, new RemoteExchange<T>(),typeReference);
    }

    /**
     * Removes and returns the value at the given list index from the named namespace.
     *
     * @param <T>        the expected type of the returned value
     * @param namespace  the cache namespace name
     * @param passphrase the passphrase used to secure namespace access
     * @param salt       the salt used to derive the namespace digest
     * @param iterations the number of digest iterations as a string
     * @param index      the zero-based list index
     * @return a {@link RemoteExchange} containing the removed value
     * @throws Exception if the bus call or deserialisation fails
     */
    public <T> RemoteExchange<T> remove (String namespace, String passphrase, String salt, String iterations, int index)  throws Exception {
        return remove (namespace, passphrase, salt, iterations, index, new TypeReference<T> (){});
    }

    /**
     * Removes and returns the value at the given list index using a custom type reference.
     *
     * @param <T>           the expected type of the returned value
     * @param namespace     the cache namespace name
     * @param passphrase    the passphrase used to secure namespace access
     * @param salt          the salt used to derive the namespace digest
     * @param iterations    the number of digest iterations as a string
     * @param index         the zero-based list index
     * @param typeReference Jackson type reference for response deserialisation
     * @return a {@link RemoteExchange} containing the removed value
     * @throws Exception if the bus call or deserialisation fails
     */
    public <T> RemoteExchange<T> remove (String namespace, String passphrase, String salt, String iterations, int index,TypeReference<T> typeReference)  throws Exception {
        RemoteExchange<T> remoteExchange = new RemoteExchange<T>();
        remoteExchange.setHeader(Headers.CACHE_NAMESPACE, namespace);
        remoteExchange.setHeader(ENCRYPTION_PASSPHRASE, passphrase);
        remoteExchange.setHeader(ENCRYPTION_SALT, salt);
        remoteExchange.setHeader(ENCRYPTION_ITERATIONS, iterations);
        remoteExchange.setHeader(CACHE_INDEX, String.valueOf(index));
        remoteExchange.setHeader(CACHE_OPERATION, CACHE_OPERATION_REMOVE);
        return request(remoteExchange, new RemoteExchange<T>(), new TypeReference<T>() {
        });
    }

    /**
     * Gets the value at the given list index from the named namespace.
     *
     * @param <T>        the expected type of the returned value
     * @param namespace  the cache namespace name
     * @param passphrase the passphrase used to secure namespace access
     * @param salt       the salt used to derive the namespace digest
     * @param iterations the number of digest iterations as a string
     * @param index      the zero-based list index
     * @return a {@link RemoteExchange} containing the value at the index
     * @throws Exception if the bus call or deserialisation fails
     */
    public <T> RemoteExchange<T> get (String namespace, String passphrase, String salt, String iterations, int index)  throws Exception {
        return get (namespace, passphrase, salt, iterations, index, new TypeReference<T> (){});
    }

    /**
     * Gets the value at the given list index using a custom type reference.
     *
     * @param <T>           the expected type of the returned value
     * @param namespace     the cache namespace name
     * @param passphrase    the passphrase used to secure namespace access
     * @param salt          the salt used to derive the namespace digest
     * @param iterations    the number of digest iterations as a string
     * @param index         the zero-based list index
     * @param typeReference Jackson type reference for response deserialisation
     * @return a {@link RemoteExchange} containing the value at the index
     * @throws Exception if the bus call or deserialisation fails
     */
    public <T> RemoteExchange<T> get (String namespace, String passphrase, String salt, String iterations, int index, TypeReference<T> typeReference)  throws Exception {
        RemoteExchange<T> remoteExchange = new RemoteExchange<T>();
        remoteExchange.setHeader(Headers.CACHE_NAMESPACE, namespace);
        remoteExchange.setHeader(ENCRYPTION_PASSPHRASE, passphrase);
        remoteExchange.setHeader(ENCRYPTION_SALT, salt);
        remoteExchange.setHeader(ENCRYPTION_ITERATIONS, iterations);
        remoteExchange.setHeader(CACHE_INDEX, String.valueOf(index));
        remoteExchange.setHeader(CACHE_OPERATION, CACHE_OPERATION_GET);
        return request(remoteExchange, new RemoteExchange<T>(), new TypeReference<T>() {
        });
    }

    /**
     * Removes and returns the value associated with the given key from the namespace map.
     *
     * @param <T>        the expected type of the returned value
     * @param namespace  the cache namespace name
     * @param passphrase the passphrase used to secure namespace access
     * @param salt       the salt used to derive the namespace digest
     * @param iterations the number of digest iterations as a string
     * @param key        the cache key to remove
     * @return a {@link RemoteExchange} containing the removed value
     * @throws Exception if the bus call or deserialisation fails
     */
    public <T> RemoteExchange<T> remove (String namespace, String passphrase, String salt, String iterations, String key)  throws Exception {
        return remove (namespace, passphrase, salt, iterations, key, new TypeReference<T> (){});
    }

    /**
     * Removes and returns the value associated with the given key using a custom type
     * reference.
     *
     * @param <T>           the expected type of the returned value
     * @param namespace     the cache namespace name
     * @param passphrase    the passphrase used to secure namespace access
     * @param salt          the salt used to derive the namespace digest
     * @param iterations    the number of digest iterations as a string
     * @param key           the cache key to remove
     * @param typeReference Jackson type reference for response deserialisation
     * @return a {@link RemoteExchange} containing the removed value
     * @throws Exception if the bus call or deserialisation fails
     */
    public <T> RemoteExchange<T> remove (String namespace, String passphrase, String salt, String iterations, String key, TypeReference<T> typeReference)  throws Exception {
        RemoteExchange<T> remoteExchange = new RemoteExchange<T>();
        remoteExchange.setHeader(Headers.CACHE_NAMESPACE, namespace);
        remoteExchange.setHeader(ENCRYPTION_PASSPHRASE, passphrase);
        remoteExchange.setHeader(ENCRYPTION_SALT, salt);
        remoteExchange.setHeader(ENCRYPTION_ITERATIONS, iterations);
        remoteExchange.setHeader(CACHE_KEY, key);
        remoteExchange.setHeader(CACHE_OPERATION, CACHE_OPERATION_REMOVE);
        return request(remoteExchange, new RemoteExchange<T>(), new TypeReference<T>() {
        });
    }

    /**
     * Evicts the value associated with the given key from the namespace map without
     * returning it.
     *
     * @param <T>        the expected type of the returned value (typically unused)
     * @param namespace  the cache namespace name
     * @param passphrase the passphrase used to secure namespace access
     * @param salt       the salt used to derive the namespace digest
     * @param iterations the number of digest iterations as a string
     * @param key        the cache key to evict
     * @return a {@link RemoteExchange} carrying the eviction result
     * @throws Exception if the bus call fails
     */
    public <T> RemoteExchange<T> evict (String namespace, String passphrase, String salt, String iterations, String key)  throws Exception {
        return evict (namespace, passphrase, salt, iterations, key, new TypeReference<T> (){});
    }

    /**
     * Evicts the value associated with the given key using a custom type reference.
     *
     * @param <T>           the expected type of the returned value (typically unused)
     * @param namespace     the cache namespace name
     * @param passphrase    the passphrase used to secure namespace access
     * @param salt          the salt used to derive the namespace digest
     * @param iterations    the number of digest iterations as a string
     * @param key           the cache key to evict
     * @param typeReference Jackson type reference for response deserialisation
     * @return a {@link RemoteExchange} carrying the eviction result
     * @throws Exception if the bus call fails
     */
    public <T> RemoteExchange<T> evict (String namespace, String passphrase, String salt, String iterations, String key, TypeReference<T> typeReference)  throws Exception {
        RemoteExchange<T> remoteExchange = new RemoteExchange<T>();
        remoteExchange.setHeader(Headers.CACHE_NAMESPACE, namespace);
        remoteExchange.setHeader(ENCRYPTION_PASSPHRASE, passphrase);
        remoteExchange.setHeader(ENCRYPTION_SALT, salt);
        remoteExchange.setHeader(ENCRYPTION_ITERATIONS, iterations);
        remoteExchange.setHeader(CACHE_KEY, key);
        remoteExchange.setHeader(CACHE_OPERATION, CACHE_OPERATION_EVICT);
        return request(remoteExchange, new RemoteExchange<T>(), new TypeReference<T>() {
        });
    }

    /**
     * Clears all map and list entries in the specified namespace.
     *
     * @param <T>        the expected type of the returned value (typically unused)
     * @param namespace  the cache namespace name
     * @param passphrase the passphrase used to secure namespace access
     * @param salt       the salt used to derive the namespace digest
     * @param iterations the number of digest iterations as a string
     * @return a {@link RemoteExchange} carrying the clear result
     * @throws Exception if the bus call fails
     */
    public <T> RemoteExchange<T> clear (String namespace, String passphrase, String salt, String iterations)  throws Exception {
        RemoteExchange<T> remoteExchange = new RemoteExchange<T>();
        remoteExchange.setHeader(Headers.CACHE_NAMESPACE, namespace);
        remoteExchange.setHeader(ENCRYPTION_PASSPHRASE, passphrase);
        remoteExchange.setHeader(ENCRYPTION_SALT, salt);
        remoteExchange.setHeader(ENCRYPTION_ITERATIONS, iterations);
        remoteExchange.setHeader(CACHE_OPERATION, CACHE_OPERATION_CLEAR);
        return request(remoteExchange, new RemoteExchange<T>(), new TypeReference<T>() {
        });
    }

    /**
     * Inserts a value at the specified index in the namespace list.
     *
     * @param <T>        the type of the value to insert
     * @param namespace  the cache namespace name
     * @param passphrase the passphrase used to secure namespace access
     * @param salt       the salt used to derive the namespace digest
     * @param iterations the number of digest iterations as a string
     * @param value      the value to insert
     * @param index      the zero-based position at which to insert the value
     * @return a {@link RemoteExchange} containing the inserted value
     * @throws Exception if the bus call or serialisation fails
     */
    public <T> RemoteExchange<T> add (String namespace, String passphrase, String salt, String iterations, T value, int index)  throws Exception {
        return add (namespace, passphrase, salt, iterations, value, index, new TypeReference<T> (){});
    }

    /**
     * Inserts a value at the specified index in the namespace list using a custom type
     * reference.
     *
     * @param <T>           the type of the value to insert
     * @param namespace     the cache namespace name
     * @param passphrase    the passphrase used to secure namespace access
     * @param salt          the salt used to derive the namespace digest
     * @param iterations    the number of digest iterations as a string
     * @param value         the value to insert
     * @param index         the zero-based position at which to insert the value
     * @param typeReference Jackson type reference for response deserialisation
     * @return a {@link RemoteExchange} containing the inserted value
     * @throws Exception if the bus call or serialisation fails
     */
    public <T> RemoteExchange<T> add (String namespace, String passphrase, String salt, String iterations, T value, int index, TypeReference<T> typeReference)  throws Exception {
        RemoteExchange<T> remoteExchange = new RemoteExchange<T>(value);
        remoteExchange.setHeader(Headers.CACHE_NAMESPACE, namespace);
        remoteExchange.setHeader(ENCRYPTION_PASSPHRASE, passphrase);
        remoteExchange.setHeader(ENCRYPTION_SALT, salt);
        remoteExchange.setHeader(ENCRYPTION_ITERATIONS, iterations);
        remoteExchange.setHeader(CACHE_INDEX, String.valueOf(index));
        remoteExchange.setHeader(CACHE_OPERATION, CACHE_OPERATION_ADD);
        return request(remoteExchange, new RemoteExchange<T>(), new TypeReference<T>() {
        });
    }

    /**
     * Appends (pushes) a value to the end of the namespace list (LIFO stack semantics).
     *
     * @param <T>        the type of the value to push
     * @param namespace  the cache namespace name
     * @param passphrase the passphrase used to secure namespace access
     * @param salt       the salt used to derive the namespace digest
     * @param iterations the number of digest iterations as a string
     * @param value      the value to push
     * @return a {@link RemoteExchange} containing the pushed value
     * @throws Exception if the bus call or serialisation fails
     */
    public <T> RemoteExchange<T> push (String namespace, String passphrase, String salt, String iterations, T value)  throws Exception {
        return push (namespace, passphrase, salt, iterations, value, new TypeReference<T> (){});
    }

    /**
     * Appends (pushes) a value to the end of the namespace list using a custom type
     * reference.
     *
     * @param <T>           the type of the value to push
     * @param namespace     the cache namespace name
     * @param passphrase    the passphrase used to secure namespace access
     * @param salt          the salt used to derive the namespace digest
     * @param iterations    the number of digest iterations as a string
     * @param value         the value to push
     * @param typeReference Jackson type reference for response deserialisation
     * @return a {@link RemoteExchange} containing the pushed value
     * @throws Exception if the bus call or serialisation fails
     */
    public <T> RemoteExchange<T> push (String namespace, String passphrase, String salt, String iterations, T value, TypeReference<T> typeReference)  throws Exception {
        RemoteExchange<T> remoteExchange = new RemoteExchange<T>(value);
        remoteExchange.setHeader(Headers.CACHE_NAMESPACE, namespace);
        remoteExchange.setHeader(ENCRYPTION_PASSPHRASE, passphrase);
        remoteExchange.setHeader(ENCRYPTION_SALT, salt);
        remoteExchange.setHeader(ENCRYPTION_ITERATIONS, iterations);
        remoteExchange.setHeader(CACHE_OPERATION, CACHE_OPERATION_PUSH);
        return request(remoteExchange, new RemoteExchange<T>(), new TypeReference<T>() {
        });
    }

    /**
     * Appends (enqueues) a value to the end of the namespace list (FIFO queue semantics).
     *
     * @param <T>        the type of the value to enqueue
     * @param namespace  the cache namespace name
     * @param passphrase the passphrase used to secure namespace access
     * @param salt       the salt used to derive the namespace digest
     * @param iterations the number of digest iterations as a string
     * @param value      the value to enqueue
     * @return a {@link RemoteExchange} containing the enqueued value
     * @throws Exception if the bus call or serialisation fails
     */
    public <T> RemoteExchange<T> enqueue (String namespace, String passphrase, String salt, String iterations, T value)  throws Exception {
        return enqueue (namespace, passphrase, salt, iterations, value, new TypeReference<T> (){});
    }

    /**
     * Appends (enqueues) a value to the end of the namespace list using a custom type
     * reference.
     *
     * @param <T>           the type of the value to enqueue
     * @param namespace     the cache namespace name
     * @param passphrase    the passphrase used to secure namespace access
     * @param salt          the salt used to derive the namespace digest
     * @param iterations    the number of digest iterations as a string
     * @param value         the value to enqueue
     * @param typeReference Jackson type reference for response deserialisation
     * @return a {@link RemoteExchange} containing the enqueued value
     * @throws Exception if the bus call or serialisation fails
     */
    public <T> RemoteExchange<T> enqueue (String namespace, String passphrase, String salt, String iterations, T value, TypeReference<T> typeReference)  throws Exception {
        RemoteExchange<T> remoteExchange = new RemoteExchange<T>(value);
        remoteExchange.setHeader(Headers.CACHE_NAMESPACE, namespace);
        remoteExchange.setHeader(ENCRYPTION_PASSPHRASE, passphrase);
        remoteExchange.setHeader(ENCRYPTION_SALT, salt);
        remoteExchange.setHeader(ENCRYPTION_ITERATIONS, iterations);
        remoteExchange.setHeader(CACHE_OPERATION, CACHE_OPERATION_ENQUEUE);
        return request(remoteExchange, new RemoteExchange<T>(), new TypeReference<T>() {
        });
    }

    /**
     * Removes and returns the last entry from the namespace list (LIFO stack semantics).
     *
     * @param <T>        the expected type of the popped value
     * @param namespace  the cache namespace name
     * @param passphrase the passphrase used to secure namespace access
     * @param salt       the salt used to derive the namespace digest
     * @param iterations the number of digest iterations as a string
     * @return a {@link RemoteExchange} containing the popped value
     * @throws Exception if the bus call or deserialisation fails
     */
    public <T> RemoteExchange<T> pop (String namespace, String passphrase, String salt, String iterations)  throws Exception {
        return pop (namespace, passphrase, salt, iterations, new TypeReference<T> (){});
    }

    /**
     * Removes and returns the last entry from the namespace list using a custom type
     * reference.
     *
     * @param <T>           the expected type of the popped value
     * @param namespace     the cache namespace name
     * @param passphrase    the passphrase used to secure namespace access
     * @param salt          the salt used to derive the namespace digest
     * @param iterations    the number of digest iterations as a string
     * @param typeReference Jackson type reference for response deserialisation
     * @return a {@link RemoteExchange} containing the popped value
     * @throws Exception if the bus call or deserialisation fails
     */
    public <T> RemoteExchange<T> pop (String namespace, String passphrase, String salt, String iterations, TypeReference<T> typeReference)  throws Exception {
        RemoteExchange<T> remoteExchange = new RemoteExchange<T>();
        remoteExchange.setHeader(Headers.CACHE_NAMESPACE, namespace);
        remoteExchange.setHeader(ENCRYPTION_PASSPHRASE, passphrase);
        remoteExchange.setHeader(ENCRYPTION_SALT, salt);
        remoteExchange.setHeader(ENCRYPTION_ITERATIONS, iterations);
        remoteExchange.setHeader(CACHE_OPERATION, CACHE_OPERATION_POP);
        return request(remoteExchange, new RemoteExchange<T>(), new TypeReference<T>() {
        });
    }

    /**
     * Removes and returns the first entry from the namespace list (FIFO queue semantics).
     *
     * @param <T>        the expected type of the dequeued value
     * @param namespace  the cache namespace name
     * @param passphrase the passphrase used to secure namespace access
     * @param salt       the salt used to derive the namespace digest
     * @param iterations the number of digest iterations as a string
     * @return a {@link RemoteExchange} containing the dequeued value
     * @throws Exception if the bus call or deserialisation fails
     */
    public <T> RemoteExchange<T> dequeue (String namespace, String passphrase, String salt, String iterations)  throws Exception {
        return dequeue (namespace, passphrase, salt, iterations, new TypeReference<T> (){});
    }

    /**
     * Removes and returns the first entry from the namespace list using a custom type
     * reference.
     *
     * @param <T>           the expected type of the dequeued value
     * @param namespace     the cache namespace name
     * @param passphrase    the passphrase used to secure namespace access
     * @param salt          the salt used to derive the namespace digest
     * @param iterations    the number of digest iterations as a string
     * @param typeReference Jackson type reference for response deserialisation
     * @return a {@link RemoteExchange} containing the dequeued value
     * @throws Exception if the bus call or deserialisation fails
     */
    public <T> RemoteExchange<T> dequeue (String namespace, String passphrase, String salt, String iterations, TypeReference<T> typeReference)  throws Exception {
        RemoteExchange<T> remoteExchange = new RemoteExchange<T>();
        remoteExchange.setHeader(Headers.CACHE_NAMESPACE, namespace);
        remoteExchange.setHeader(ENCRYPTION_PASSPHRASE, passphrase);
        remoteExchange.setHeader(ENCRYPTION_SALT, salt);
        remoteExchange.setHeader(ENCRYPTION_ITERATIONS, iterations);
        remoteExchange.setHeader(CACHE_OPERATION, CACHE_OPERATION_DEQUEUE);
        return request(remoteExchange, new RemoteExchange<T>(), new TypeReference<T>() {
        });
    }

    /**
     * Retrieves the first (index 0) entry from the namespace list without removing it.
     *
     * @param <T>        the expected type of the returned value
     * @param namespace  the cache namespace name
     * @param passphrase the passphrase used to secure namespace access
     * @param salt       the salt used to derive the namespace digest
     * @param iterations the number of digest iterations as a string
     * @return a {@link RemoteExchange} containing the first list entry
     * @throws Exception if the bus call or deserialisation fails
     */
    public <T> RemoteExchange<T> first (String namespace, String passphrase, String salt, String iterations)  throws Exception {
        return first (namespace, passphrase, salt, iterations, new TypeReference<T> (){});
    }

    /**
     * Retrieves the first entry from the namespace list using a custom type reference.
     *
     * @param <T>           the expected type of the returned value
     * @param namespace     the cache namespace name
     * @param passphrase    the passphrase used to secure namespace access
     * @param salt          the salt used to derive the namespace digest
     * @param iterations    the number of digest iterations as a string
     * @param typeReference Jackson type reference for response deserialisation
     * @return a {@link RemoteExchange} containing the first list entry
     * @throws Exception if the bus call or deserialisation fails
     */
    public <T> RemoteExchange<T> first (String namespace, String passphrase, String salt, String iterations, TypeReference<T> typeReference)  throws Exception {
        RemoteExchange<T> remoteExchange = new RemoteExchange<T>();
        remoteExchange.setHeader(Headers.CACHE_NAMESPACE, namespace);
        remoteExchange.setHeader(ENCRYPTION_PASSPHRASE, passphrase);
        remoteExchange.setHeader(ENCRYPTION_SALT, salt);
        remoteExchange.setHeader(ENCRYPTION_ITERATIONS, iterations);
        remoteExchange.setHeader(CACHE_OPERATION, CACHE_OPERATION_FIRST);
        return request(remoteExchange, new RemoteExchange<T>(), new TypeReference<T>() {
        });
    }

    /**
     * Retrieves the last entry from the namespace list without removing it.
     *
     * @param <T>        the expected type of the returned value
     * @param namespace  the cache namespace name
     * @param passphrase the passphrase used to secure namespace access
     * @param salt       the salt used to derive the namespace digest
     * @param iterations the number of digest iterations as a string
     * @return a {@link RemoteExchange} containing the last list entry
     * @throws Exception if the bus call or deserialisation fails
     */
    public <T> RemoteExchange<T> last (String namespace, String passphrase, String salt, String iterations)  throws Exception {
        return last (namespace, passphrase, salt, iterations, new TypeReference<T> (){});
    }

    /**
     * Retrieves the last entry from the namespace list using a custom type reference.
     *
     * @param <T>           the expected type of the returned value
     * @param namespace     the cache namespace name
     * @param passphrase    the passphrase used to secure namespace access
     * @param salt          the salt used to derive the namespace digest
     * @param iterations    the number of digest iterations as a string
     * @param typeReference Jackson type reference for response deserialisation
     * @return a {@link RemoteExchange} containing the last list entry
     * @throws Exception if the bus call or deserialisation fails
     */
    public <T> RemoteExchange<T> last (String namespace, String passphrase, String salt, String iterations, TypeReference<T> typeReference)  throws Exception {
        RemoteExchange<String> remoteExchange = new RemoteExchange<String>();
        remoteExchange.setHeader(Headers.CACHE_NAMESPACE, namespace);
        remoteExchange.setHeader(ENCRYPTION_PASSPHRASE, passphrase);
        remoteExchange.setHeader(ENCRYPTION_SALT, salt);
        remoteExchange.setHeader(ENCRYPTION_ITERATIONS, iterations);
        remoteExchange.setHeader(CACHE_OPERATION, CACHE_OPERATION_LAST);
        return request(remoteExchange, new RemoteExchange<T>(), new TypeReference<T>() {
        });
    }

    /**
     * Returns the number of entries currently in the namespace list.
     *
     * @param namespace  the cache namespace name
     * @param passphrase the passphrase used to secure namespace access
     * @param salt       the salt used to derive the namespace digest
     * @param iterations the number of digest iterations as a string
     * @return a {@link RemoteExchange} containing the list size as an {@link Integer}
     * @throws Exception if the bus call or deserialisation fails
     */
    public RemoteExchange<Integer> size (String namespace, String passphrase, String salt, String iterations)  throws Exception {
        RemoteExchange<Integer> remoteExchange = new RemoteExchange<Integer>();
        remoteExchange.setHeader(Headers.CACHE_NAMESPACE, namespace);
        remoteExchange.setHeader(ENCRYPTION_PASSPHRASE, passphrase);
        remoteExchange.setHeader(ENCRYPTION_SALT, salt);
        remoteExchange.setHeader(ENCRYPTION_ITERATIONS, iterations);
        remoteExchange.setHeader(CACHE_OPERATION, CACHE_OPERATION_SIZE);
        return request(remoteExchange, new RemoteExchange<Integer>(), new TypeReference<Integer>() {
        });
    }

    /**
     * Returns all key-value pairs in the namespace as a map.
     *
     * @param namespace  the cache namespace name
     * @param passphrase the passphrase used to secure namespace access
     * @param salt       the salt used to derive the namespace digest
     * @param iterations the number of digest iterations as a string
     * @return a {@link RemoteExchange} containing the full namespace map
     * @throws Exception if the bus call or deserialisation fails
     */
    public RemoteExchange<Map<String,Object>> map (String namespace, String passphrase, String salt, String iterations)  throws Exception {
        RemoteExchange<Map<String,String>> remoteExchange = new RemoteExchange<>();
        remoteExchange.setHeader(Headers.CACHE_NAMESPACE, namespace);
        remoteExchange.setHeader(ENCRYPTION_PASSPHRASE, passphrase);
        remoteExchange.setHeader(ENCRYPTION_SALT, salt);
        remoteExchange.setHeader(ENCRYPTION_ITERATIONS, iterations);
        remoteExchange.setHeader(CACHE_OPERATION, CACHE_OPERATION_MAP);
        return request(remoteExchange, new RemoteExchange<Map<String,Object>>(), new TypeReference<Map<String,Object>>() {
        });
    }

    /**
     * Returns all entries in the namespace list.
     *
     * @param namespace  the cache namespace name
     * @param passphrase the passphrase used to secure namespace access
     * @param salt       the salt used to derive the namespace digest
     * @param iterations the number of digest iterations as a string
     * @return a {@link RemoteExchange} containing the full namespace list
     * @throws Exception if the bus call or deserialisation fails
     */
    public RemoteExchange<List<Object>> list (String namespace, String passphrase, String salt, String iterations)  throws Exception {
        RemoteExchange<List<Object>> remoteExchange = new RemoteExchange<>();
        remoteExchange.setHeader(Headers.CACHE_NAMESPACE, namespace);
        remoteExchange.setHeader(ENCRYPTION_PASSPHRASE, passphrase);
        remoteExchange.setHeader(ENCRYPTION_SALT, salt);
        remoteExchange.setHeader(ENCRYPTION_ITERATIONS, iterations);
        remoteExchange.setHeader(CACHE_OPERATION, CACHE_OPERATION_LIST);
        return request(remoteExchange, new RemoteExchange<List<Object>>(), new TypeReference<List<Object>>() {
        });
    }

    /**
     * Stashes a text value for the default time-to-live.
     *
     * @param value the text to stash
     * @return a {@link RemoteExchange} containing the generated one-time key
     * @throws Exception if the value is refused or the bus call fails
     */
    public RemoteExchange<String> stash (String value) throws Exception {
        return stash(value, "");
    }

    /**
     * Stashes a text value that can be read once, with {@link #unstash(String)}.
     *
     * @param value the text to stash
     * @param ttl   time-to-live in seconds as a string, at least 1; the default applies when empty
     * @return a {@link RemoteExchange} containing the generated one-time key
     * @throws Exception if the value or time-to-live is refused or the bus call fails
     */
    public RemoteExchange<String> stash (String value, String ttl) throws Exception {
        RemoteExchange<String> remoteExchange = new RemoteExchange<>(value);
        remoteExchange.setHeader(CACHE_TTL, ttl);
        remoteExchange.setHeader(CACHE_OPERATION, CACHE_OPERATION_STASH);
        return request(remoteExchange, new RemoteExchange<String>(), new TypeReference<String>() {
        });
    }

    /**
     * Removes and returns a stashed value. A key works once.
     *
     * @param key the key returned by {@code stash}
     * @return a {@link RemoteExchange} containing the stashed text
     * @throws Exception if the key is unknown, expired or already used, or the bus call fails
     */
    public RemoteExchange<String> unstash (String key) throws Exception {
        RemoteExchange<String> remoteExchange = new RemoteExchange<>();
        remoteExchange.setHeader(CACHE_KEY, key);
        remoteExchange.setHeader(CACHE_OPERATION, CACHE_OPERATION_UNSTASH);
        return request(remoteExchange, new RemoteExchange<String>(), new TypeReference<String>() {
        });
    }

}
