package org.chthonios.core.conf.zookeeper;

import org.apache.camel.component.zookeeper.cluster.ZooKeeperClusterService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import static org.chthonios.core.conf.Properties.*;

/**
 * <p>Configuration for Apache Camel master components cluster service, which uses
 * Zookeeper as the distributed leader election coordinator.</p>
 *
 * <p>Unit tests use a FileLockClusterService in the non-distributed context.</p>
 *
 * @since 1.0.0
 */

@Configuration
public class ZookeeperConf {

    @Value(CAMEL_COMPONENT_ZK_SERVICE_ID) private String id;
    @Value(CAMEL_COMPONENT_ZK_SERVICE_NODES) private String nodes;
    @Value(CAMEL_COMPONENT_ZK_SERVICE_BASE_PATH) private String basePath;

    /**
     * Returns a {@link ZooKeeperClusterService} configured with the Chthonios ZooKeeper connection
     * settings, used by Apache Camel's master component for distributed leader election.
     *
     * <p>Not active in the {@code unit-test} Spring profile — tests use a
     * {@code FileLockClusterService} instead — nor in the {@code standalone} profile, which runs a
     * single instance without leader election.</p>
     *
     * @return the configured {@link ZooKeeperClusterService} bean
     */
    @Bean
    @Profile("!unit-test & !standalone")
    ZooKeeperClusterService zooKeeperClusterService(){
        ZooKeeperClusterService service = new ZooKeeperClusterService();
        service.setId(this.id);
        service.setNodes(this.nodes);
        service.setBasePath(this.basePath);
        return service;
    }
}
