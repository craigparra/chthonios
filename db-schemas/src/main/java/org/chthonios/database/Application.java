package org.chthonios.database;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.ComponentScan;

import org.springframework.stereotype.Component;

import static org.chthonios.core.conf.Components.*;
import static org.chthonios.core.conf.Components.PACKAGE_CORE_API;
import static org.chthonios.core.conf.Components.PACKAGE_CORE_BUS;
import static org.chthonios.core.conf.Components.PACKAGE_CORE_CONF_JACKSON;
import static org.chthonios.core.conf.Components.PACKAGE_CORE_SDK;
import static org.chthonios.core.conf.Components.PACKAGE_LDAP;

/**
 * Springboot application for running and deploying the master (default) database, and
 * microservice sub-schemas.
 *
 * @since 1.0.0
 */

@SpringBootApplication
@Component(APPLICATION_DB_SCHEMAS)
@ComponentScan(basePackages = {
        PACKAGE_CORE_API,
        PACKAGE_CORE_SDK,
        PACKAGE_CORE_BUS,
        PACKAGE_CORE_CONF_JACKSON,
        PACKAGE_DATABASE
})
public class Application {
    /**
     * Application entry point.
     *
     * @param args command-line arguments passed to Spring Boot
     */
    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }
}
