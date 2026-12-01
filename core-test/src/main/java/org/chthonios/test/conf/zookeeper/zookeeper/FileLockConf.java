package org.chthonios.test.conf.zookeeper.zookeeper;

import org.apache.camel.component.file.cluster.FileLockClusterService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import static org.chthonios.core.conf.Properties.CAMEL_COMPONENT_ZK_SERVICE_ID;

/**
 * Camel file-lock cluster service configuration for unit tests.
 *
 * <p>Provides a local file-system-based {@link FileLockClusterService} as a drop-in
 * replacement for ZooKeeper-based cluster coordination during test execution.</p>
 *
 * @since 1.0.0
 */
@Configuration
public class FileLockConf {

    @Value(CAMEL_COMPONENT_ZK_SERVICE_ID) private String id;

    /**
     * Creates a {@link FileLockClusterService} backed by the local filesystem.
     *
     * <p>Locks are written to {@code target/locks} so they are cleaned up with the Maven build.</p>
     *
     * @return configured file-lock cluster service instance
     */
    @Bean
    FileLockClusterService fileLockClusterService(){
        FileLockClusterService service = new FileLockClusterService();
        service.setId(this.id);
        service.setRoot("target/locks");
        return service;
    }
}

