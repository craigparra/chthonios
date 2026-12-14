package org.chthonios.iac.conf;

import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

import static org.chthonios.core.conf.Components.*;

@Configuration
@ComponentScan(
        basePackages = {
                PACKAGE_CACHE,
                PACKAGE_CORE_BUS,
                PACKAGE_CORE_CONF_JACKSON,
                PACKAGE_CORE_LANG,
                PACKAGE_DATASTORE,
                PACKAGE_ENCRYPTION,
                PACKAGE_IAC,
                PACKAGE_IAM,
                PACKAGE_LDAP_SDK
        }
)
public class TestConf {
}
