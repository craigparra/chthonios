package org.chthonios.jwt;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.stereotype.Component;

import static org.chthonios.core.conf.Components.*;

/**
 * Spring Boot entry point for the Chthonios JSON Web Token (JWT) service.
 *
 * <p>This application provides JWT issuance, verification, and key-export operations
 * via Apache Camel routes and a REST API layer. It scans the cache SDK, core bus,
 * core SDK, core API, core Jackson, and JWT packages to compose the service context.</p>
 *
 * @since 1.0.0
 */
@SpringBootApplication ()
@Component(APPLICATION_JWT)
@ComponentScan(basePackages = {
        PACKAGE_CACHE_SDK,
        PACKAGE_CORE_CONF_JACKSON,
        PACKAGE_CORE_BUS,
        PACKAGE_CORE_SDK,
        PACKAGE_CORE_API,
        PACKAGE_JWT,
})
public class Application {

    /**
     * Launches the JWT service Spring Boot application.
     *
     * @param args command-line arguments forwarded to {@link SpringApplication}
     */
    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }

}
