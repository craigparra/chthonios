package org.chthonios.cli;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.servlet.support.SpringBootServletInitializer;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

import static org.chthonios.core.conf.Components.*;

@SpringBootApplication
@Configuration(APPLICATION_CLI)
@ComponentScan(basePackages = {
        PACKAGE_CACHE_SDK,
        PACKAGE_CLI,
        PACKAGE_CORE_API,
        PACKAGE_CORE_BUS,
        PACKAGE_CORE_CONF_JACKSON,
        PACKAGE_CORE_SDK,
        PACKAGE_DATASTORE_SDK,
        PACKAGE_ENCRYPTION_SERVICE,
        PACKAGE_GITLAB_SDK,
        PACKAGE_IAC_SDK,
        PACKAGE_JWT_SDK,
        PACKAGE_KUBERNETES_SDK
})
/**
 * Spring Boot application entry point for the Chthonios CLI service.
 *
 * <p>Bootstraps the CLI service with all required Chthonios component packages scanned,
 * including core, encryption, IAC, and other SDK packages.
 *
 * @author Chthonios
 * @since 1.0.0
 */
public class Application extends SpringBootServletInitializer {

    /**
     * Launches the Spring Boot application.
     *
     * @param args command-line arguments passed to the JVM
     */
    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }

    /**
     * Configures the Spring application builder for WAR deployment.
     *
     * @param application the Spring application builder
     * @return the configured application builder
     */
    protected SpringApplicationBuilder configure(SpringApplicationBuilder application) {
        return application.sources(Application.class);
    }

}
