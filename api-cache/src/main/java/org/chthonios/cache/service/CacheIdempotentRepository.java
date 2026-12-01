package org.chthonios.cache.service;

import tools.jackson.core.type.TypeReference;
import org.chthonios.cache.sdk.Cache;
import org.apache.camel.spi.IdempotentRepository;
import org.apache.camel.support.service.ServiceSupport;
import org.apache.camel.util.ObjectHelper;

/**
 * <p>Apache Camel {@link IdempotentRepository}. implementation, using the Cache</p>
 *
 * @since 1.0.0
 */
public class CacheIdempotentRepository extends ServiceSupport implements IdempotentRepository {

    private final Cache cache;
    private final String repositoryName;
    private final String timeToLive;

    private final String idle;
    private final String salt;
    private final String iterations;


    public CacheIdempotentRepository(Cache cache, String repositoryName, long timeToLive, long idle, String salt, String iterations) {
        this.cache = cache;
        this.repositoryName = repositoryName;
        this.timeToLive = String.valueOf(timeToLive);
        this.idle = String.valueOf(idle);;
        this.salt = salt;
        this.iterations = iterations;
    }


    @Override
    protected void doStart() throws Exception {
        ObjectHelper.notNull(cache, "cache");
    }

    @Override
    protected void doStop() throws Exception {
    }

    @Override
    public boolean add(String key) {
        if (contains(key)) {
            return false;
        }
        ObjectHelper.notNull(cache, "key");
        try {
            return key.equals(cache.put(repositoryName,salt, salt,iterations, key, key, this.timeToLive, this.idle, new TypeReference<String>() {},false).getBody());
        } catch ( Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public boolean confirm(String key) {
        return true;
    }

    @Override
    public boolean contains(String key) {
        ObjectHelper.notNull(cache, "key");
        try {
                return key.equals(this.cache.get(repositoryName,salt, salt,iterations, key).getBody());
        } catch ( Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public boolean remove(String key) {
        ObjectHelper.notNull(cache, "key");
        try {
                return key.equals(cache.remove(repositoryName,salt, salt,iterations, key).getBody());
        } catch ( Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public void clear() {
        try {
            cache.clear(repositoryName,repositoryName, salt,iterations);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

}
