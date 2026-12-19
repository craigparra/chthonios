package org.chthonios.cache.conf;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.chthonios.core.conf.Components.*;
import static org.chthonios.core.conf.Properties.*;

/**
 *  Reserved cache namespaces pre-configured for use on the bus.
 *
 * @since 1.0.0
 */
@Configuration
public class ReservedNamespaceConf {

    @Value(CACHE_NAMESPACE) private String cacheNamespace;
    @Value(CACHE_NAMESPACE_RESERVED_ADMIN) private String cacheNamespaceStore;
    @Value(CACHE_NAMESPACE_PASSPHRASE) private String cacheNamespacePassphrase;
    @Value(CACHE_NAMESPACE_RESERVED_JWT) private String reservedNamespaceJWT;
    @Value(CACHE_NAMESPACE_RESERVED_JWT_PASSPHRASE) private String reservedNamespaceJWTPassphrase;
    @Value(CACHE_NAMESPACE_RESERVED_IAM) private String reservedNamespaceIAM;
    @Value(CACHE_NAMESPACE_RESERVED_IAM_PASSPHRASE) private String reservedNamespaceIAMPassphrase;
    @Value(CACHE_NAMESPACE_RESERVED_STASH) private String reservedNamespaceStash;
    @Value(CACHE_NAMESPACE_RESERVED_STASH_PASSPHRASE) private String reservedNamespaceStashPassphrase;

    /**
     * Produces a {@link Map} of reserved cache namespace names to their passphrases.
     *
     * <p>The map is populated in insertion order ({@link LinkedHashMap}) and covers
     * all platform-reserved namespaces: the default cache namespace, the admin store,
     * and the JWT, IAM and stash namespaces. The
     * {@link org.chthonios.cache.service.CacheService} uses this map to
     * enforce passphrase validation before granting access to any reserved
     * namespace.</p>
     *
     * @return an ordered map of namespace name → passphrase for all reserved namespaces
     */
    @Bean()
    public Map<String, String> reservedNamespaces (){
        Map<String, String> map = new LinkedHashMap<>();
        map.put(this.cacheNamespace,this.cacheNamespacePassphrase);
        map.put(this.cacheNamespaceStore,this.cacheNamespacePassphrase);
        map.put(this.reservedNamespaceJWT,this.reservedNamespaceJWTPassphrase);
        map.put(this.reservedNamespaceIAM,this.reservedNamespaceIAMPassphrase);
        map.put(this.reservedNamespaceStash,this.reservedNamespaceStashPassphrase);
        map.put(CACHE_IDEMPOTENT_REPOSITORY_DAY,this.cacheNamespacePassphrase);
        map.put(CACHE_IDEMPOTENT_REPOSITORY_HOUR,this.cacheNamespacePassphrase);
        map.put(CACHE_IDEMPOTENT_REPOSITORY_WEEK,this.cacheNamespacePassphrase);
        return map;
    }
}
