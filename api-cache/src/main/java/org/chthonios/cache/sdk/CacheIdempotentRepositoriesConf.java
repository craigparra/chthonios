package org.chthonios.cache.sdk;

import org.chthonios.cache.service.CacheIdempotentRepository;
import org.apache.camel.spi.IdempotentRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import static org.chthonios.core.conf.Components.*;
import static org.chthonios.core.conf.Properties.*;

/**
 * <p>Preconfigured Apache Camel {@link IdempotentRepository} components</p>
 *
 * @since 1.0.0
 */
@Configuration
public class CacheIdempotentRepositoriesConf {

    @Value(CACHE_NAMESPACE_PASSPHRASE) private String passphrase;
    @Value(CACHE_NAMESPACE_ITERATIONS) private String iterations;

    /**
     * Preconfigured Apache Camel {@link IdempotentRepository} components, TTL 1 day.
     *
     * @return a fully configured  {@link IdempotentRepository}
     */
    @Bean (CACHE_IDEMPOTENT_REPOSITORY_HOUR)
    IdempotentRepository cacheIdempotentRepositoryHour(@Autowired Cache Cache){
        return new CacheIdempotentRepository(Cache, CACHE_IDEMPOTENT_REPOSITORY_HOUR,   3600,  3600, passphrase, iterations );
    }

    /**
     * Preconfigured Apache Camel {@link IdempotentRepository} components, TTL 1 day.
     *
     * @return a fully configured  {@link IdempotentRepository}
     */
    @Bean (CACHE_IDEMPOTENT_REPOSITORY_DAY)
    IdempotentRepository cacheIdempotentRepositoryDay(@Autowired Cache Cache){
        return new CacheIdempotentRepository(Cache, CACHE_IDEMPOTENT_REPOSITORY_DAY,   3600*24,  3600*24, passphrase, iterations );
    }

    /**
     * Preconfigured Apache Camel {@link IdempotentRepository} component, TTL 1 week.
     *
     * @return a fully configured  {@link IdempotentRepository}
     */
    @Bean (CACHE_IDEMPOTENT_REPOSITORY_WEEK)
    IdempotentRepository cacheIdempotentRepositoryWeek(@Autowired Cache Cache){
        return new CacheIdempotentRepository(Cache, CACHE_IDEMPOTENT_REPOSITORY_WEEK,   3600*24*7,  3600*24*7, passphrase, iterations );
    }

}
