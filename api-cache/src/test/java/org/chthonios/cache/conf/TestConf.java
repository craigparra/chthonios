package org.chthonios.cache.conf;

import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

import static org.chthonios.core.conf.Components.*;

@Configuration
@ComponentScan(basePackages = {
        PACKAGE_TEST_CONF_HAZELCAST,
        PACKAGE_TEST_CONF_ZOOKEEPER,
})
public class TestConf {

}
