package org.chthonios.iac;


import org.chthonios.iac.sdk.ResourceKnativeEvent;
import org.chthonios.iac.service.publication.ExplicitPublisher;
import org.chthonios.iac.service.publication.PublicationDirectory;
import org.chthonios.iac.service.publication.PublicationSettings;
import org.chthonios.knative.conf.KnativeProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.stereotype.Component;

import static org.chthonios.core.conf.Components.*;

/**
 * Spring Boot entry point for the Chthonios IAC (Integration as Code) service.
 *
 * <p>Bootstraps the application with component scanning across all required
 * Chthonios core, Knative, encryption, and IAC packages.</p>
 *
 * @since 1.0.0
 */
@SpringBootApplication
@Component(APPLICATION_IAC)
@ComponentScan(basePackages = {
        PACKAGE_CACHE_SDK,
        PACKAGE_CORE_API,
        PACKAGE_CORE_BUS,
        PACKAGE_CORE_CONF_JACKSON,
        PACKAGE_CORE_CONF_OPENAPI,
        PACKAGE_CORE_CONF_ZOOKEEPER,
        PACKAGE_CORE_SDK,
        PACKAGE_DATASTORE_SDK,
        PACKAGE_ENCRYPTION_SERVICE,
        PACKAGE_IAC,
        "org.chthonios.knative",
        PACKAGE_KUBERNETES_SDK
})
public class Application  {

    // SDK-only consumers such as the CLI have no local publisher or IAC authority.
    /** Provides the publisher that routes and rules use to send CloudEvents. */
    @Bean(ResourceKnativeEvent.BEAN_NAME)
    ResourceKnativeEvent resourceKnativeEvent(PublicationSettings settings, ExplicitPublisher publisher) {
        return new ResourceKnativeEvent(settings, publisher);
    }

    /** Tells the publication directory which Knative connections this deployment configures. */
    @Bean
    PublicationDirectory.Connections publicationConnections(KnativeProperties properties) {
        return properties::isConfigured;
    }

    /**
     * Launches the Spring Boot application context.
     *
     * @param args command-line arguments passed to Spring Boot
     */
    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }

}
