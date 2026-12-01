package org.chthonios.encryption;


import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.stereotype.Component;

import static org.chthonios.core.conf.Components.*;

/**
 * Springboot application for running and deploying the {@link org.chthonios.encryption.service.EncryptionService}
 * as an independent microservice.
 *
 * @since 1.0.0
 */
@SpringBootApplication
@Component(APPLICATION_ENCRYPTION)
@ComponentScan(basePackages = {
        PACKAGE_CORE_API,
        PACKAGE_CORE_BUS,
        PACKAGE_CORE_CONF_JACKSON,
        PACKAGE_CORE_SDK,
        PACKAGE_ENCRYPTION,
        })
public class Application {

    /**
     * Application entry point.
     *
     * @param args command-line arguments passed to the Spring Boot launcher
     */
    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }

}
