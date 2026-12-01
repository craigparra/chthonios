package org.chthonios.cache;


import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.stereotype.Component;

import static org.chthonios.core.conf.Components.*;

/**
 * Spring Boot entry point for the Chthonios Cache Service.
 *
 * <p>Bootstraps the cache microservice, registering it on the bus as
 * {@code APPLICATION_CACHE} and scanning the core and encryption packages
 * that are shared across deployable modules.</p>
 *
 * @since 1.0.0
 */
@SpringBootApplication
@Component(APPLICATION_CACHE)
@ComponentScan(basePackages = {
        PACKAGE_CACHE,
        PACKAGE_CORE_API,
        PACKAGE_CORE_BUS,
        PACKAGE_CORE_CONF_JACKSON,
        PACKAGE_CORE_CONF_ZOOKEEPER,
        PACKAGE_CORE_SDK,
        PACKAGE_ENCRYPTION_SERVICE,
})
public class Application {

    /**
     * Launches the Chthonios Cache Service application.
     *
     * @param args command-line arguments passed to the Spring application context
     */
    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }

}
