package org.chthonios.iac.conf;

import org.apache.camel.component.file.cluster.FileLockClusterService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import static org.chthonios.core.conf.Properties.CAMEL_COMPONENT_ZK_SERVICE_ID;

@Configuration
public class FileLockConf {

    @Value(CAMEL_COMPONENT_ZK_SERVICE_ID) private String id;

    @Bean
    FileLockClusterService fileLockClusterService(){
        FileLockClusterService service = new FileLockClusterService();
        service.setId(this.id);
        service.setRoot("target/locks");
        return service;
    }
}

