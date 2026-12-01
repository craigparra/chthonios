package org.chthonios.bom;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.stereotype.Component;

import static org.chthonios.core.conf.Components.*;

/**
 * Springboot application for running and deploying the {@link org.chthonios.core.bus.VersionsRoutes}
 * as an independent microservice, with an empty audience, signifying ALL registers services respond with BOM data.
 *
 * @since 1.0.0
 */
@SpringBootApplication
@Component(APPLICATION_BOM)
@ComponentScan(basePackages = {
        PACKAGE_CORE_CONF_JACKSON,
        PACKAGE_CORE_API,
        PACKAGE_CORE_BUS,
        PACKAGE_CORE_SDK,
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
