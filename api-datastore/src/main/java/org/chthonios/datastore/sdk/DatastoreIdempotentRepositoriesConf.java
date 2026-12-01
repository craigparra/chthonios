package org.chthonios.datastore.sdk;


import org.chthonios.datastore.service.DatastoreIdempotentRepository;
import org.apache.camel.spi.IdempotentRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import static org.chthonios.core.conf.Components.*;

/**
 * <p>Preconfigured Apache Camel {@link IdempotentRepository} components</p>
 *
 * @since 1.0.0
 */
@Configuration
public class DatastoreIdempotentRepositoriesConf {

    @Value("${chthonios.service.datastore.namespace.secret:changeit}") private String passphrase;
    @Value("${chthonios.service.datastore.namespace.iterations:1}") private String iterations;

    /**
     * Preconfigured Apache Camel {@link IdempotentRepository} components, TTL 1 day.
     *
     * @return a fully configured  {@link IdempotentRepository}
     */
    @Bean (DATASTORE_IDEMPOTENT_REPOSITORY)
    IdempotentRepository datastoreIdempotentRepository(@Autowired Datastore datastore){
        return new DatastoreIdempotentRepository(datastore, DATASTORE_IDEMPOTENT_REPOSITORY, passphrase, iterations );
    }

}
