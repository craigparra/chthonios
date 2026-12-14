package org.chthonios.iam.conf;

import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

import static org.chthonios.core.conf.Components.*;

@Configuration("iamTestConf")
@ComponentScan(
        basePackages = {
                PACKAGE_CACHE,
                PACKAGE_CORE_BUS,
                PACKAGE_ENCRYPTION,
                PACKAGE_TEST_CONF_ZOOKEEPER
        }
)
public class TestConf {
}
