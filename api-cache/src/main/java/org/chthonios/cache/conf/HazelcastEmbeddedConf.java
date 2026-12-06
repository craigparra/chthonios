package org.chthonios.cache.conf;

import com.hazelcast.core.HazelcastInstance;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import static org.chthonios.core.conf.Components.CACHE_HZ_REMOTE_INSTANCE;
import static org.chthonios.core.conf.Properties.CAMEL_COMPONENT_HZ_CLUSTER_NAME;
import static org.chthonios.core.conf.Properties.PROFILE_EMBEDDED;

/**
 * Embedded Hazelcast configuration for the {@code standalone} and {@code in-memory} profiles.
 *
 * <p>Runs the cache service's Hazelcast member inside this JVM in place of the client to a remote cluster
 * ({@link HazelcastConf}). Only this JVM's cache operations use it, through the bean, so it is a
 * {@link LoopbackHazelcast} member: discovery off, listening only on loopback on an ephemeral port.</p>
 *
 * @since 1.0.0
 */
@Configuration
@Profile(PROFILE_EMBEDDED)
public class HazelcastEmbeddedConf {

    @Value(CAMEL_COMPONENT_HZ_CLUSTER_NAME) private String clusterName;

    /**
     * Creates the embedded, loopback-only {@link HazelcastInstance}.
     *
     * @return a new in-process Hazelcast member private to this JVM
     */
    @Bean(CACHE_HZ_REMOTE_INSTANCE)
    HazelcastInstance hazelcastInstance() {
        return LoopbackHazelcast.newInstance(clusterName);
    }
}
