package org.chthonios.jwt.conf;

import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;


import static org.chthonios.core.conf.Components.*;

@Configuration
@ComponentScan(basePackages = {
//        "org.chthonios.encryption.*",
//        "org.chthonios.cache.*",
        PACKAGE_CACHE,
        PACKAGE_ENCRYPTION_SERVICE,
        PACKAGE_TEST_CONF_ZOOKEEPER
        })
public class TestConf {

}
