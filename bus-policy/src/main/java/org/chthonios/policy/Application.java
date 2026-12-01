package org.chthonios.policy;


import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

import static org.chthonios.core.conf.Components.*;

/**
 * Spring Boot application entry point for the Policy Gateway microservice.
 * <p>
 * The Policy Gateway enforces JWT-based authentication and audience-scoped
 * authorisation before routing requests to downstream services.
 *
 * @since 1.0.0
 */
@SpringBootApplication
@Configuration(APPLICATION_POLICY)
@ComponentScan(basePackages = {
        PACKAGE_CORE_API,
        PACKAGE_CORE_SDK,
        PACKAGE_CORE_BUS,
        PACKAGE_CORE_CONF_JACKSON,
        PACKAGE_JWT_SDK,
        PACKAGE_IAM_SDK,
        PACKAGE_POLICY
})
public class Application {

    /**
     * Starts the Policy Spring Boot application.
     *
     * @param args command-line arguments passed to the application
     */
    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }

}
