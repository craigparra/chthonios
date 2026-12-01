package org.chthonios.ldap;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.stereotype.Component;

import static org.chthonios.core.conf.Components.*;

/**
 * Springboot application for running and deploying the LDAP adapter
 * as an independent microservice.
 *
 * @since 1.0.0
 */

@SpringBootApplication
@Component(APPLICATION_LDAP)
@ComponentScan(basePackages = {
        PACKAGE_CORE_API,
        PACKAGE_CORE_SDK,
        PACKAGE_CORE_BUS,
        PACKAGE_CORE_CONF_JACKSON,
        PACKAGE_LDAP
})
public class Application {


    /**
     * Starts the LDAP adapter Spring Boot application.
     *
     * @param args command-line arguments passed to the application
     */
    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }

}
