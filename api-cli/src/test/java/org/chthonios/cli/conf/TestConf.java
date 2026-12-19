package org.chthonios.cli.conf;


import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

import static org.chthonios.core.conf.Components.*;

/**
 * Spring test configuration for the CLI module integration tests.
 *
 * <p>Scans the CLI package and all required support packages.
 *
 * @since 1.0.0
 */
@Configuration
@ComponentScan(basePackages = {
        PACKAGE_CLI,
        PACKAGE_ENCRYPTION_SERVICE,
        PACKAGE_CORE_API,
        PACKAGE_CORE_BUS,
        PACKAGE_CORE_CONF_JACKSON,
        PACKAGE_CORE_SDK,
        PACKAGE_CACHE,
        PACKAGE_DATASTORE_SDK,
        PACKAGE_JWT_SDK,
        PACKAGE_TEST_CONF_ZOOKEEPER,
        PACKAGE_IAC_SDK
})
public class TestConf {


}
