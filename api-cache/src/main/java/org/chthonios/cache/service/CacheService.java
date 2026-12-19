package org.chthonios.cache.service;

import com.hazelcast.collection.IList;
import com.hazelcast.core.HazelcastInstance;
import com.hazelcast.map.IMap;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.core.lang.ResourceNotFoundException;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.encryption.service.EncryptionService;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;

import static org.chthonios.core.bus.Headers.CORRELATION_ID;
import static org.chthonios.core.conf.Components.*;
import static org.chthonios.core.conf.Properties.*;

/**
 * <p>The Cache service provides bus access to basic cache (map and list)
 * operations.  It is a singleton facade over {@see http://www.hazelcast.com/}.</p>
 *
 * @since 1.0.0
 */
@Component(CACHE_SERVICE)
public class CacheService {

    Logger logger = LoggerFactory.getLogger(CacheService.class);

    @Autowired
    Map<String, String> reservedNamespaces;
    @Autowired
    @Qualifier(CACHE_HZ_REMOTE_INSTANCE)
    HazelcastInstance hazelcastInstance;
    @Autowired
    EncryptionService encryptionService;

    @Value(CACHE_DEFAULT_NAMESPACE) private String defaultNamespace;
    @Value(CACHE_DEFAULT_ITERATIONS) private String defaultIterations;
    @Value(CACHE_DEFAULT_TTL) private String defaultTtl;
    @Value(CACHE_DEFAULT_IDLE) private String defaultIdle;

    @Value(CACHE_NAMESPACE_TTL)
    private String defaultTTLSeconds;
    @Value(CACHE_NAMESPACE_IDLE)
    private String defaultIdleSeconds;
    @Value(CACHE_NAMESPACE)
    private String cacheNamespace;
    @Value(CACHE_NAMESPACE_PASSPHRASE)
    private String cacheNamespacePassphrase;
    @Value(CACHE_NAMESPACE_ITERATIONS)
    private String cacheNamespaceIterations;
    @Value(CACHE_NAMESPACE_RESERVED_STASH)
    private String stashNamespace;
    @Value(CACHE_NAMESPACE_RESERVED_STASH_PASSPHRASE)
    private String stashPassphrase;

    private static final int STASH_KEY_BYTES = 32;
    private final SecureRandom random = new SecureRandom();

    /*
    =================
    NAMESPACE METHODS
    =================
    */
    private IMap<String, String> getNamespaceCache() throws Exception {
        String cacheNameDigest = this.encryptionService.digest(cacheNamespacePassphrase, Integer.parseInt(cacheNamespaceIterations), cacheNamespace);
        return hazelcastInstance.getMap(cacheNameDigest);
    }

    private IMap<String, String> getNamespaceStore() throws Exception {
        String cacheNameDigest = this.encryptionService.digest(cacheNamespacePassphrase, Integer.parseInt(cacheNamespaceIterations), cacheNamespace);
        return hazelcastInstance.getMap(cacheNameDigest);
    }

    /**
     * Resolves namespace credentials and obtains a lease using the configured lifetime and idle
     * timeout.
     *
     * @param namespace namespace supplied by the caller
     * @param secret passphrase used to access the namespace
     * @param salt salt used for the namespace digest
     * @param iterations digest iteration count in decimal form
     * @return the namespace digest and effective credentials for subsequent cache operations
     * @throws Exception if the credentials are rejected or the namespace lease cannot be obtained
     */
    private LeasedNamespace leaseNamespace(String namespace, String secret, String salt, String iterations) throws Exception {
        return this.leaseNamespace(namespace, secret, salt, iterations, this.defaultTTLSeconds, this.defaultIdleSeconds);
    }

    /**
     * Effective cache settings returned after namespace access has been checked.
     *
     * @param digest digest addressing the namespace data
     * @param passphrase effective namespace passphrase
     * @param salt effective namespace salt
     * @param iterations effective digest iteration count
     */
    private record LeasedNamespace(String digest, String passphrase, String salt, int iterations) {}

    /**
     * Resolves namespace credentials and obtains a lease using the requested expiry settings.
     *
     * @param namespace namespace supplied by the caller
     * @param secret passphrase used to access the namespace
     * @param salt salt used for the namespace digest
     * @param iterations digest iteration count in decimal form
     * @param ttl lease lifetime in seconds
     * @param idle maximum idle time in seconds
     * @return the namespace digest and effective credentials for subsequent cache operations
     * @throws Exception if the credentials are rejected or the namespace lease cannot be obtained
     */
    private LeasedNamespace leaseNamespace(String namespace, String secret, String salt, String iterations, String ttl, String idle) throws Exception {
        String name = StringUtils.defaultIfEmpty(namespace, defaultNamespace);
        String passphrase = StringUtils.defaultIfEmpty(secret, name);
        String effectiveSalt = StringUtils.defaultIfEmpty(salt, name);
        int count = Integer.parseInt(StringUtils.defaultIfEmpty(iterations, defaultIterations));
        String digest = leaseNamespaceDigest(name, passphrase, effectiveSalt, count, ttl, idle);
        return new LeasedNamespace(digest, passphrase, effectiveSalt, count);
    }

    /**
     * Checks the configured secret for a reserved namespace or leases the namespace in Hazelcast. A
     * new lease records the secret digest with the requested expiry.
     *
     * @param namespace namespace supplied by the caller
     * @param secret passphrase used to access the namespace
     * @param salt salt used for the namespace digest
     * @param iterations digest iteration count in decimal form
     * @param ttl lease lifetime in seconds
     * @param idle maximum idle time in seconds
     * @return the digest used to address the namespace data
     * @throws Exception if the credentials are rejected or the namespace lease cannot be obtained
     */
    private String leaseNamespaceDigest(String namespace, String secret, String salt, int iterations, String ttl, String idle) throws Exception {

        if (reservedNamespaces == null || reservedNamespaces.isEmpty()) {
            throw new IllegalStateException("Cache reserved namespaces is empty or null.");
        }
        if (reservedNamespaces.get(namespace) != null && StringUtils.isEmpty(reservedNamespaces.get(namespace))) {
            throw new IllegalAccessException(String.format("Cache namespace %s is reserved but not configured.", namespace));
        }
        if (StringUtils.isNotEmpty(reservedNamespaces.get(namespace)) && !reservedNamespaces.get(namespace).equals(secret)) {
            throw new IllegalAccessException("Cache reserved namespace secret is invalid.");
        }

        // return if reserved
        if (reservedNamespaces.get(namespace) != null) return this.encryptionService.digest(salt, iterations, namespace);

        IMap<String, String> map = getNamespaceCache();
        String namespaceKey = this.encryptionService.digest(cacheNamespacePassphrase, Integer.parseInt(cacheNamespaceIterations), namespace);
        String secretDigest = this.encryptionService.digest(cacheNamespacePassphrase, Integer.parseInt(cacheNamespaceIterations), secret);
        String result = map.get(namespaceKey);
        // If the namespace name exists in the namespace cache (avoid trying to take a lock)
        if (result != null) {
            // Check the validity of the provided secret
            if (!secretDigest.equals(result)) {
                throw new IllegalAccessException("Cache namespace secret is invalid.");
            }
        }
        // If the namespace name does not exist, add it to the cache with its secret (ok try taking a lock)
        else {
            boolean fetched = false;
            while (!fetched && map.tryLock(namespaceKey)) {
                try {
                    result = map.get(namespaceKey);
                    // If the namespace name still does not exist in the namespace cache (wasn't created by a remote thread already)
                    if (result == null) {
                        map.put(namespaceKey, secretDigest, Long.parseLong(ttl), TimeUnit.SECONDS, Long.parseLong(idle), TimeUnit.SECONDS);
                        logger.info("Leased cache namespace " + namespace + " for " + CORRELATION_ID + " " + ThreadLocalState.headers.get().get(CORRELATION_ID));
                    }
                } finally {
                    map.unlock(namespaceKey);
                }
                fetched = true;
            }
        }
        return storeNamespaceDigest(namespace, namespaceKey, salt, iterations);
    }

    /**
     * Derives the namespace digest and attempts to register it under the namespace key while holding
     * the Hazelcast lock.
     *
     * @param namespace namespace to digest
     * @param namespaceKey key in the namespace store
     * @param salt salt used for the namespace digest
     * @param iterations number of digest iterations
     * @return the computed namespace digest
     * @throws Exception if digest generation or access to the namespace store fails
     */
    private String storeNamespaceDigest(String namespace, String namespaceKey, String salt, int iterations) throws Exception {
        String namespaceDigest = this.encryptionService.digest(salt, iterations, namespace);
        IMap<String, String> map = getNamespaceStore();
        String result = map.get(namespaceKey);
        // If the namespace digest doesn't in the namespace cache (avoids trying to take a lock)
        if (result == null) {
            boolean fetched = false;
            while (!fetched && map.tryLock(namespaceKey)) {
                try {
                    map.put(namespaceKey, namespaceDigest);
                } finally {
                    map.unlock(namespaceKey);
                }
                fetched = true;
            }
        }
        return namespaceDigest;
    }

    /**
     * Scans for expired namespaces and destroys their backing Hazelcast maps and lists.
     *
     * <p>A namespace is considered expired when its entry is absent from the namespace
     * cache (i.e., its TTL has elapsed) but still present in the namespace store. This
     * method iterates the store, identifies such keys, clears and destroys both the
     * {@link IMap} and the {@link IList} associated with each expired namespace digest,
     * then removes the store entry.</p>
     *
     * @throws Exception if Hazelcast operations fail
     */
    public void recycleNamespaces() throws Exception {
        IMap<String, String> namespaceCache = getNamespaceCache();
        IMap<String, String> namespaceStore = getNamespaceStore();
        List<String> expiredNamespaces = namespaceStore.keySet().stream().filter(namespaceKey ->
                namespaceCache.get(namespaceKey) == null
        ).toList();

        expiredNamespaces.forEach(namespaceKey -> {
            IMap<String, String> map = hazelcastInstance.getMap(namespaceStore.get(namespaceKey));
            map.clear();
            map.destroy();
            IList<String> list = hazelcastInstance.getList(namespaceStore.get(namespaceKey));
            list.clear();
            list.destroy();
            namespaceStore.remove(namespaceKey);
        });
    }

    /*
    ===========
    MAP METHODS
    ===========
    */

    /**
     * Returns all key-value pairs stored in the specified namespace as a plain map.
     *
     * <p>Each value is decrypted using the provided passphrase. Keys are Base64-decoded
     * from the encrypted payload prefix.</p>
     *
     * @param namespace  the cache namespace name
     * @param passphrase the passphrase used to decrypt values
     * @param salt       the salt used to derive the namespace digest
     * @param iterations the number of digest iterations as a string
     * @return an ordered map of plaintext key → plaintext value for all entries
     * @throws Exception if namespace leasing, decryption, or Hazelcast access fails
     */
    public Map<String, String> map(String namespace, String passphrase, String salt, String iterations) throws Exception {
        var lease = leaseNamespace(namespace, passphrase, salt, iterations);
        IMap<String, String> map = hazelcastInstance.getMap(lease.digest());
        Map<String, String> result = new LinkedHashMap<>();
        for (String it : map.values()) {
            String decryptedResult = this.encryptionService.decrypt(lease.passphrase(), it);
            String key = new String(Base64.getDecoder().decode(decryptedResult != null ? decryptedResult.substring(0, decryptedResult.indexOf(' ')) : ""));
            String value = decryptedResult != null ? decryptedResult.substring((decryptedResult.contains(" ") ? decryptedResult.indexOf(" ") + 2 : 0)) : "";
            result.put(key, value);
        }
        return result;
    }

    /**
     * Stores an encrypted key-value pair in the specified namespace with explicit TTL and
     * idle timeout.
     *
     * @param namespace  the cache namespace name
     * @param passphrase the passphrase used to encrypt the value
     * @param salt       the salt used to derive the namespace and key digests
     * @param iterations the number of digest iterations as a string
     * @param key        the plaintext cache key; must not be empty
     * @param value      the plaintext cache value; must not be empty
     * @param ttl        time-to-live in seconds as a string
     * @param idle       max idle time in seconds as a string
     * @throws IllegalStateException if the key or value is empty or null
     * @throws Exception             if namespace leasing, encryption, or Hazelcast access fails
     */
    public void put(String namespace, String passphrase, String salt, String iterations, String key, String value, String ttl, String idle) throws Exception {
        if (StringUtils.isEmpty(key)) {
            throw new IllegalStateException("Cache key is empty or null.");
        }
        if (StringUtils.isEmpty(value)) {
            throw new IllegalStateException("Cache value is empty or null.");
        }
        ttl = StringUtils.defaultIfEmpty(ttl, defaultTtl);
        idle = StringUtils.defaultIfEmpty(idle, defaultIdle);
        var lease = leaseNamespace(namespace, passphrase, salt, iterations, ttl, idle);
        String keyDigest = this.encryptionService.digest(lease.salt(), lease.iterations(), key);
        String keyEncoded = Base64.getEncoder().encodeToString(key.getBytes());
        String encryptedValue = this.encryptionService.encrypt(lease.passphrase(), keyEncoded + "  " + value);

        IMap<String, String> map = hazelcastInstance.getMap(lease.digest());

        boolean fetched = false;
        while (!fetched && map.tryLock(keyDigest)) {
            try {
                map.put(keyDigest, encryptedValue, Long.parseLong(ttl), TimeUnit.SECONDS, Long.parseLong(idle), TimeUnit.SECONDS);
            } finally {
                map.unlock(keyDigest);
            }
            fetched = true;
        }
    }

    /**
     * Retrieves and decrypts a value from the specified namespace by key.
     *
     * @param namespace  the cache namespace name
     * @param passphrase the passphrase used to decrypt the value
     * @param salt       the salt used to derive the namespace and key digests
     * @param iterations the number of digest iterations as a string
     * @param key        the plaintext cache key; must not be empty
     * @return the decrypted plaintext value, or an empty string if the key is absent
     * @throws IllegalStateException if the key is empty or null
     * @throws Exception             if namespace leasing, decryption, or Hazelcast access fails
     */
    public String get(String namespace, String passphrase, String salt, String iterations, String key) throws Exception {
        if (StringUtils.isEmpty(key)) {
            throw new IllegalStateException("Cache key is empty or null.");
        }
        var lease = leaseNamespace(namespace, passphrase, salt, iterations);
        String keyDigest = this.encryptionService.digest(lease.salt(), lease.iterations(), key);
        IMap<String, String> map = hazelcastInstance.getMap(lease.digest());
        return Objects.toString(entryValue(this.encryptionService.decrypt(lease.passphrase(), map.get(keyDigest))), "");
    }

    /** Strips the encoded key that {@code put} stores in front of each map value; null stays null. */
    private static String entryValue(String decrypted) {
        return decrypted == null ? null : decrypted.substring(decrypted.contains(" ") ? decrypted.indexOf(" ") + 2 : 0);
    }

    /**
     * Evicts (removes without returning the value) a key from the specified namespace map.
     *
     * <p>Unlike {@link #remove(String, String, String, String, String)}, eviction does
     * not decrypt or return the previous value; it is a faster operation suitable for
     * cache invalidation.</p>
     *
     * @param namespace  the cache namespace name
     * @param passphrase the passphrase used for namespace leasing
     * @param salt       the salt used to derive the namespace and key digests
     * @param iterations the number of digest iterations as a string
     * @param key        the plaintext cache key; must not be empty
     * @return the raw (encrypted) value that was evicted, or {@code null} if absent
     * @throws IllegalStateException if the key is empty or null
     * @throws Exception             if namespace leasing or Hazelcast access fails
     */
    public String evict(String namespace, String passphrase, String salt, String iterations, String key) throws Exception {
        if (StringUtils.isEmpty(key)) {
            throw new IllegalStateException("Cache key is empty or null.");
        }
        var lease = leaseNamespace(namespace, passphrase, salt, iterations);
        String keyDigest = this.encryptionService.digest(lease.salt(), lease.iterations(), key);
        IMap<String, String> map = hazelcastInstance.getMap(lease.digest());
        String result = map.get(keyDigest);
        map.evict(keyDigest);
        return result;
    }

    /**
     * Removes and returns the decrypted value associated with a key from the namespace map.
     *
     * @param namespace  the cache namespace name
     * @param passphrase the passphrase used to decrypt the removed value
     * @param salt       the salt used to derive the namespace and key digests
     * @param iterations the number of digest iterations as a string
     * @param key        the plaintext cache key
     * @return the decrypted plaintext value that was removed, or {@code null} if absent
     * @throws Exception if namespace leasing, decryption, or Hazelcast access fails
     */
    public String remove(String namespace, String passphrase, String salt, String iterations, String key) throws Exception {
        var lease = leaseNamespace(namespace, passphrase, salt, iterations);
        String keyDigest = this.encryptionService.digest(lease.salt(), lease.iterations(), key);
        IMap<String, String> map = hazelcastInstance.getMap(lease.digest());
        return entryValue(this.encryptionService.decrypt(lease.passphrase(), map.remove(keyDigest)));
    }

    /**
     * Clears all entries from both the map and the list in the specified namespace.
     *
     * @param namespace  the cache namespace name
     * @param passphrase the passphrase used for namespace leasing
     * @param salt       the salt used to derive the namespace digest
     * @param iterations the number of digest iterations as a string
     * @throws Exception if namespace leasing or Hazelcast access fails
     */
    public void clear(String namespace, String passphrase, String salt, String iterations) throws Exception {
        var lease = leaseNamespace(namespace, passphrase, salt, iterations);
        IMap<String, String> map = hazelcastInstance.getMap(lease.digest());
        map.clear();
        IList<String> list = hazelcastInstance.getList(lease.digest());
        list.clear();
    }

    /*
    =============
    STASH METHODS
    =============
    */

    /**
     * Stores a value in the reserved stash namespace under a new random key. The value can be read
     * only once, with {@link #unstash(String)}, and has no idle timeout.
     *
     * @param value the plaintext value to stash; must not be empty
     * @param ttl   time-to-live in seconds as a string, at least 1; the default applies when empty
     * @return the generated key, which is safe to use in a URL
     * @throws BadRequestException if the value is empty or the time-to-live is not a positive number
     * @throws Exception           if encryption or Hazelcast access fails
     */
    public String stash(String value, String ttl) throws Exception {
        if (StringUtils.isEmpty(value)) {
            throw new BadRequestException("Stash value is empty or null.");
        }
        String effectiveTtl = StringUtils.defaultIfEmpty(ttl, defaultTtl);
        if (!isPositive(effectiveTtl)) {
            throw new BadRequestException("Stash time-to-live must be a positive number of seconds.");
        }
        byte[] bytes = new byte[STASH_KEY_BYTES];
        String key;
        do {
            random.nextBytes(bytes);
            key = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        } while (key.startsWith("-")); // A command line would read that as an option.
        // An empty idle would fall back to the default; zero means none.
        put(stashNamespace, stashPassphrase, null, null, key, value, effectiveTtl, "0");
        return key;
    }

    /**
     * Removes and returns a stashed value. A key works once.
     *
     * @param key the key returned by {@link #stash(String, String)}; surrounding whitespace is ignored
     * @return the plaintext value
     * @throws BadRequestException       if the key is empty
     * @throws ResourceNotFoundException if the key is unknown, expired or already used
     * @throws Exception                 if decryption or Hazelcast access fails
     */
    public String unstash(String key) throws Exception {
        if (StringUtils.isBlank(key)) {
            throw new BadRequestException("Stash key is empty or null.");
        }
        String value = remove(stashNamespace, stashPassphrase, null, null, key.strip());
        if (value == null) {
            throw new ResourceNotFoundException("Stash key is unknown, expired or already used.");
        }
        return value;
    }

    private static boolean isPositive(String seconds) {
        try {
            return Long.parseLong(seconds) > 0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /*
    ============
    LIST METHODS
    ============
    */

    /**
     * Returns all entries in the namespace list as a decrypted list of strings.
     *
     * @param namespace  the cache namespace name
     * @param passphrase the passphrase used to decrypt each list entry
     * @param salt       the salt used to derive the namespace digest
     * @param iterations the number of digest iterations as a string
     * @return a list of decrypted plaintext values in list order
     * @throws Exception if namespace leasing, decryption, or Hazelcast access fails
     */
    public List<String> list(String namespace, String passphrase, String salt, String iterations) throws Exception {
        var lease = leaseNamespace(namespace, passphrase, salt, iterations);
        List<String> list = hazelcastInstance.getList(lease.digest());
        List<String> result = new ArrayList<>();
        for (String it : list) {
            result.add(this.encryptionService.decrypt(lease.passphrase(), it));
        }
        return result;
    }

    /**
     * Inserts an encrypted value at the specified index in the namespace list.
     *
     * @param namespace  the cache namespace name
     * @param passphrase the passphrase used to encrypt the value
     * @param salt       the salt used to derive the namespace digest
     * @param iterations the number of digest iterations as a string
     * @param value      the plaintext value to insert; must not be empty
     * @param index      the zero-based position at which to insert the value
     * @return the plaintext value that was inserted
     * @throws IllegalStateException if the value is empty or null
     * @throws BadRequestException   if the index is outside the list
     * @throws Exception             if namespace leasing, encryption, or Hazelcast access fails
     */
    public String add(String namespace, String passphrase, String salt, String iterations, String value, int index) throws Exception {
        if (StringUtils.isEmpty(value)) {
            throw new IllegalStateException("List value is empty or null.");
        }
        var lease = leaseNamespace(namespace, passphrase, salt, iterations);
        String encryptedValue = this.encryptionService.encrypt(lease.passphrase(), value);

        List<String> list = hazelcastInstance.getList(lease.digest());
        return checkIndex(() -> {
            list.add(index, encryptedValue);
            return value;
        });
    }

    /**
     * Removes and returns the decrypted value at the specified index in the namespace list.
     *
     * @param namespace  the cache namespace name
     * @param passphrase the passphrase used to decrypt the removed value
     * @param salt       the salt used to derive the namespace digest
     * @param iterations the number of digest iterations as a string
     * @param index      the zero-based position of the value to remove
     * @return the decrypted plaintext value that was removed
     * @throws BadRequestException if the index is outside the list
     * @throws Exception if namespace leasing, decryption, or Hazelcast access fails
     */
    public String remove(String namespace, String passphrase, String salt, String iterations, int index) throws Exception {
        return checkIndex(() -> removeAt(namespace, passphrase, salt, iterations, index));
    }

    /**
     * Retrieves and decrypts the value at the specified index in the namespace list.
     *
     * @param namespace  the cache namespace name
     * @param passphrase the passphrase used to decrypt the value
     * @param salt       the salt used to derive the namespace digest
     * @param iterations the number of digest iterations as a string
     * @param index      the zero-based position of the value to retrieve
     * @return the decrypted plaintext value at the given index
     * @throws BadRequestException if the index is outside the list
     * @throws Exception if namespace leasing, decryption, or Hazelcast access fails
     */
    public String get(String namespace, String passphrase, String salt, String iterations, int index) throws Exception {
        return checkIndex(() -> getAt(namespace, passphrase, salt, iterations, index));
    }

    /**
     * Returns the number of entries currently in the namespace list.
     *
     * @param namespace  the cache namespace name
     * @param passphrase the passphrase used for namespace leasing
     * @param salt       the salt used to derive the namespace digest
     * @param iterations the number of digest iterations as a string
     * @return the current list size
     * @throws Exception if namespace leasing or Hazelcast access fails
     */
    public int size(String namespace, String passphrase, String salt, String iterations) throws Exception {
        var lease = leaseNamespace(namespace, passphrase, salt, iterations);
        List<String> list = hazelcastInstance.getList(lease.digest());
        return list.size();
    }

    /**
     * Retrieves and decrypts the first (index 0) entry in the namespace list.
     *
     * @param namespace  the cache namespace name
     * @param passphrase the passphrase used to decrypt the value
     * @param salt       the salt used to derive the namespace digest
     * @param iterations the number of digest iterations as a string
     * @return the decrypted plaintext value at index 0, or an empty string if the list is empty
     * @throws Exception if namespace leasing, decryption, or Hazelcast access fails
     */
    public String first(String namespace, String passphrase, String salt, String iterations) throws Exception {
        return emptyIfNone(() -> getAt(namespace, passphrase, salt, iterations, 0));
    }

    /**
     * Retrieves and decrypts the last entry in the namespace list.
     *
     * @param namespace  the cache namespace name
     * @param passphrase the passphrase used to decrypt the value
     * @param salt       the salt used to derive the namespace digest
     * @param iterations the number of digest iterations as a string
     * @return the decrypted plaintext value at the last index, or an empty string if the list is empty
     * @throws Exception if namespace leasing, decryption, or Hazelcast access fails
     */
    public String last(String namespace, String passphrase, String salt, String iterations) throws Exception {
        int size = this.size(namespace, passphrase, salt, iterations);
        return emptyIfNone(() -> getAt(namespace, passphrase, salt, iterations, size - 1));
    }

    /**
     * Appends (pushes) an encrypted value to the end of the namespace list (LIFO stack
     * semantics when paired with {@link #pop}).
     *
     * @param namespace  the cache namespace name
     * @param passphrase the passphrase used to encrypt the value
     * @param salt       the salt used to derive the namespace digest
     * @param iterations the number of digest iterations as a string
     * @param value      the plaintext value to push
     * @return the plaintext value that was pushed
     * @throws Exception if namespace leasing, encryption, or Hazelcast access fails
     */
    public String push(String namespace, String passphrase, String salt, String iterations, String value) throws Exception {
        int size = this.size(namespace, passphrase, salt, iterations);
        return this.add(namespace, passphrase, salt, iterations, value, size);
    }

    /**
     * Removes and returns the last entry from the namespace list (LIFO stack semantics
     * when paired with {@link #push}).
     *
     * @param namespace  the cache namespace name
     * @param passphrase the passphrase used to decrypt the popped value
     * @param salt       the salt used to derive the namespace digest
     * @param iterations the number of digest iterations as a string
     * @return the decrypted plaintext value that was removed from the end of the list, or an empty string if it is empty
     * @throws Exception if namespace leasing, decryption, or Hazelcast access fails
     */
    public String pop(String namespace, String passphrase, String salt, String iterations) throws Exception {
        int size = this.size(namespace, passphrase, salt, iterations);
        return emptyIfNone(() -> removeAt(namespace, passphrase, salt, iterations, size - 1));
    }

    /**
     * Appends (enqueues) an encrypted value to the end of the namespace list (FIFO queue
     * semantics when paired with {@link #dequeue}).
     *
     * @param namespace  the cache namespace name
     * @param passphrase the passphrase used to encrypt the value
     * @param salt       the salt used to derive the namespace digest
     * @param iterations the number of digest iterations as a string
     * @param value      the plaintext value to enqueue
     * @return the plaintext value that was enqueued
     * @throws Exception if namespace leasing, encryption, or Hazelcast access fails
     */
    public String enqueue(String namespace, String passphrase, String salt, String iterations, String value) throws Exception {
        int size = this.size(namespace, passphrase, salt, iterations);
        this.add(namespace, passphrase, salt, iterations, value, size);
        return value;
    }

    /**
     * Removes and returns the first entry from the namespace list (FIFO queue semantics
     * when paired with {@link #enqueue}).
     *
     * @param namespace  the cache namespace name
     * @param passphrase the passphrase used to decrypt the dequeued value
     * @param salt       the salt used to derive the namespace digest
     * @param iterations the number of digest iterations as a string
     * @return the decrypted plaintext value that was removed from the front of the list, or an empty string if it is empty
     * @throws Exception if namespace leasing, decryption, or Hazelcast access fails
     */
    public String dequeue(String namespace, String passphrase, String salt, String iterations) throws Exception {
        return emptyIfNone(() -> removeAt(namespace, passphrase, salt, iterations, 0));
    }

    /** Removes an entry, failing with {@link IndexOutOfBoundsException} when there is none. */
    private String removeAt(String namespace, String passphrase, String salt, String iterations, int index) throws Exception {
        var lease = leaseNamespace(namespace, passphrase, salt, iterations);
        List<String> list = hazelcastInstance.getList(lease.digest());
        return this.encryptionService.decrypt(lease.passphrase(), list.remove(index));
    }

    /** Reads an entry, failing with {@link IndexOutOfBoundsException} when there is none. */
    private String getAt(String namespace, String passphrase, String salt, String iterations, int index) throws Exception {
        var lease = leaseNamespace(namespace, passphrase, salt, iterations);
        List<String> list = hazelcastInstance.getList(lease.digest());
        return this.encryptionService.decrypt(lease.passphrase(), list.get(index));
    }

    /** Reports an index that the list does not have as the caller's mistake. */
    private static String checkIndex(Callable<String> operation) throws Exception {
        try {
            return operation.call();
        } catch (IndexOutOfBoundsException e) {
            throw new BadRequestException(e.getMessage());
        }
    }

    /** Gives an empty value when the list has no entry, including when another caller takes the last one first. */
    private static String emptyIfNone(Callable<String> read) throws Exception {
        try {
            return read.call();
        } catch (IndexOutOfBoundsException e) {
            return "";
        }
    }
}
