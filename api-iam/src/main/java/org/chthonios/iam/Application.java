package org.chthonios.iam;

import org.chthonios.iam.service.IamService;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

import static org.chthonios.core.conf.Components.*;

/**
 * Springboot application for running and deploying the {@link IamService} as an
 * independent microservice.
 *
 * @since 1.0.0
 */
@SpringBootApplication
@Configuration(APPLICATION_IAM)
@ComponentScan(basePackages = {
        PACKAGE_LDAP_SDK,
        PACKAGE_CACHE_SDK,
        PACKAGE_ENCRYPTION_SERVICE,
        PACKAGE_JWT_SDK,
        PACKAGE_CORE_API,
        PACKAGE_CORE_BUS,
        PACKAGE_CORE_CONF_JACKSON,
        PACKAGE_CORE_CONF_OPENAPI,
        PACKAGE_CORE_SDK,
        PACKAGE_IAM
})
public class Application {
    /**
     * Application entry point; bootstraps the Spring context and starts the embedded server.
     *
     * @param args command-line arguments passed to the Spring application
     */
    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }
}
