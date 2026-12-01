package org.chthonios;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.stereotype.Component;

import static org.chthonios.core.conf.Components.DEPLOYMENT_BUNDLE_STANDALONE;

/**
 * Springboot application for running and deploying the Chthonios
 * as a standalone "micro-lith".
 *
 * @since 1.0.0
 */
@SpringBootApplication
@Component(DEPLOYMENT_BUNDLE_STANDALONE)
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
