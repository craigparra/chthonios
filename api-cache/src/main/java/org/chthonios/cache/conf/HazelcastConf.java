package org.chthonios.cache.conf;

import com.hazelcast.client.HazelcastClient;
import com.hazelcast.client.config.ClientConfig;
import com.hazelcast.client.config.ClientNetworkConfig;
import com.hazelcast.core.HazelcastInstance;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import static org.chthonios.core.conf.Components.CACHE_HZ_REMOTE_INSTANCE;
import static org.chthonios.core.conf.Properties.*;

/**
 *  Hazelcast (remote) configuration.
 *
 * @since 1.0.0
 */
@Configuration
public class HazelcastConf {

    @Value(CAMEL_COMPONENT_HZ_CLUSTER_NAME) private String clusterName;
    @Value(CAMEL_COMPONENT_HZ_CLUSTER_ADDRESS_1) private String address1;
    @Value(CAMEL_COMPONENT_HZ_CLUSTER_ADDRESS_2) private String address2;
    @Value(CAMEL_COMPONENT_HZ_CLUSTER_ADDRESS_3) private String address3;
    @Value(CAMEL_COMPONENT_HZ_CLUSTER_ADDRESS_4) private String address4;

    /**
     * Produces a Hazelcast client {@link HazelcastInstance} connected to the remote
     * Hazelcast cluster.
     *
     * <p>Auto-detection is disabled; up to four cluster member addresses are
     * registered from application properties. An address value of {@code "0"} is
     * treated as absent and skipped. Not active under the {@code standalone} and {@code in-memory}
     * profiles, which run an embedded instance instead ({@link HazelcastEmbeddedConf}).</p>
     *
     * @return a fully configured remote {@link HazelcastInstance}
     */
    @Bean (CACHE_HZ_REMOTE_INSTANCE)
    @Profile(PROFILE_NOT_EMBEDDED)
    HazelcastInstance remoteHazelcastInstance(){
        ClientConfig clientConfig = new ClientConfig();
        clientConfig.setClusterName(this.clusterName);
        ClientNetworkConfig clientNetworkConfig = clientConfig.getNetworkConfig();
        clientNetworkConfig.getAutoDetectionConfig().setEnabled(false);

        if (!"0".equals( this.address1) ) {
            clientNetworkConfig.addAddress(this.address1);
        }
        if (!"0".equals(this.address2) ) {
            clientNetworkConfig.addAddress(this.address2);
        }
        if (!"0".equals(this.address3) ) {
            clientNetworkConfig.addAddress(this.address3);
        }
        if (!"0".equals(this.address4) ) {
            clientNetworkConfig.addAddress(this.address4);
        }
        return HazelcastClient.newHazelcastClient(clientConfig);
    }
}
