package org.chthonios.iac.conf;

import com.hazelcast.config.Config;
import com.hazelcast.core.Hazelcast;
import com.hazelcast.core.HazelcastInstance;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import static org.chthonios.core.conf.Components.CACHE_HZ_REMOTE_INSTANCE;
import static org.chthonios.core.conf.Properties.CAMEL_COMPONENT_HZ_CLUSTER_NAME;

@Configuration
public class HazelcastEmbeddedConf {
    @Value(CAMEL_COMPONENT_HZ_CLUSTER_NAME)
    String clusterName;

    @Bean(CACHE_HZ_REMOTE_INSTANCE)
    public HazelcastInstance hazelcastInstance() {
        Config config = new Config();
        config.setClusterName(clusterName);
        return Hazelcast.newHazelcastInstance(config);
    }
}
