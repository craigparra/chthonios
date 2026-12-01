package org.chthonios.test.conf.hazelcast.hazelcast;

import com.hazelcast.config.Config;
import com.hazelcast.core.Hazelcast;
import com.hazelcast.core.HazelcastInstance;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import static org.chthonios.core.conf.Components.*;
import static org.chthonios.core.conf.Properties.*;

/**
 * Embedded Hazelcast configuration for unit tests.
 *
 * <p>Spins up an in-process {@link com.hazelcast.core.HazelcastInstance} so that tests
 * run against a real (but ephemeral) Hazelcast node without requiring an external cluster.</p>
 *
 * @since 1.0.0
 */
@Configuration
@ComponentScan(basePackages = {
        PACKAGE_CACHE,
        PACKAGE_ENCRYPTION_SERVICE,
        })
public class HazelcastEmbeddedConf {

    @Value(CAMEL_COMPONENT_HZ_CLUSTER_NAME) private String clusterName;

    /**
     * Creates an embedded {@link HazelcastInstance} for the {@code unit-test} Spring profile.
     *
     * @return a new in-process Hazelcast instance configured with the test cluster name
     */
    @Bean (CACHE_HZ_REMOTE_INSTANCE)
    @Profile(PROFILE_UNIT_TEST)
    HazelcastInstance hazelcastInstance(){
        Config config = new Config();
        config.setClusterName(clusterName);
        return Hazelcast.newHazelcastInstance(config);
    }

}
