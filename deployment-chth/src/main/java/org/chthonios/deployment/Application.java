package org.chthonios.deployment;

import org.chthonios.iac.sdk.ResourceKnativeEvent;
import org.chthonios.iac.service.publication.ExplicitPublisher;
import org.chthonios.iac.service.publication.PublicationDirectory;
import org.chthonios.iac.service.publication.PublicationSettings;
import org.chthonios.knative.conf.KnativeProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.core.env.Environment;

import static org.chthonios.core.conf.Components.*;
import static org.chthonios.core.conf.Properties.PROFILE_STANDALONE;

/**
 * Runs IAC and IAM for people outside the network.
 *
 * <p>The cache, datastore and encryption services run in this JVM too, but their controllers are open by design, for
 * trusted networks only. This scan takes their other packages and leaves the controllers out. {@code MappedPathsTest}
 * pins what is served.</p>
 *
 * <p>The modules' own {@code Application} classes are left out as well. Each has a scan of its own, which would bring
 * those controllers back.</p>
 *
 * @since 1.0.0
 */
@SpringBootApplication
@ComponentScan(
        basePackages = {
                PACKAGE_CORE_API,
                PACKAGE_CORE_BUS,
                PACKAGE_CORE_CONF_JACKSON,
                PACKAGE_CORE_CONF_ZOOKEEPER,
                PACKAGE_CORE_SDK,
                PACKAGE_CACHE_BUS,
                "org.chthonios.cache.conf",
                PACKAGE_CACHE_SDK,
                PACKAGE_CACHE_SERVICE,
                "org.chthonios.datastore.bus",
                "org.chthonios.datastore.conf",
                PACKAGE_DATASTORE_SDK,
                "org.chthonios.datastore.service",
                "org.chthonios.encryption.bus",
                PACKAGE_ENCRYPTION_SDK,
                PACKAGE_ENCRYPTION_SERVICE,
                PACKAGE_IAC,
                PACKAGE_IAM,
                "org.chthonios.knative",
                PACKAGE_LDAP_SDK
        },
        excludeFilters = @ComponentScan.Filter(type = FilterType.REGEX, pattern = {
                "org\\.chthonios\\.(iac|iam)\\.Application",
                ".*\\.IacMessageApi",
                ".*\\.RealmMessageApi",
                ".*\\.VersionsApi",
                ".*\\.HealthMessageApi",
                ".*\\.HealthApi"
        }))
public class Application {

    /** Checks the settings that have no default. It is static so that it runs before the other beans. */
    @Bean
    static RequiredSettings requiredSettings(Environment environment) {
        return new RequiredSettings(environment);
    }

    /** Limits what a caller can make this server hold in memory. */
    @Bean
    BodyLimit bodyLimit(@Value("${chthonios.deployment.max-body:2000000}") int max) {
        return new BodyLimit(max);
    }

    /** Provides the publisher that routes and rules use to send CloudEvents, as IAC's own application does. */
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
     * Starts the server, always as a single instance with an embedded cache.
     *
     * @param args command-line arguments passed to Spring Boot
     */
    public static void main(String[] args) {
        var application = new SpringApplication(Application.class);
        application.setAdditionalProfiles(PROFILE_STANDALONE);
        try {
            application.run(args);
        } catch (Throwable e) {
            // Spring Boot has logged it. Hazelcast's threads would keep this process, and its container, alive.
            System.exit(1);
        }
    }
}
