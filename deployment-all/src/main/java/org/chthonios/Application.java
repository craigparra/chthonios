package org.chthonios;

import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.AbstractEnvironment;
import org.springframework.stereotype.Component;

import java.util.Map;

import static org.chthonios.core.conf.Components.DEPLOYMENT_BUNDLE_STANDALONE;
import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.chthonios.core.conf.Properties.PROFILE_STANDALONE;

/**
 * Springboot application for running and deploying the Chthonios
 * as a standalone "micro-lith".
 *
 * <p>With no profile set, the {@code standalone} profile is active: everything runs embedded in this JVM, with
 * file stores under {@code chthonios.home}. It is Spring's default profile (in place of {@code default}), so the
 * {@code @Profile} conditions on the embedded Hazelcast, LDAP and leader-election beans match too. Activate
 * {@code compose} for the services in compose.yml. {@code SPRING_PROFILES_DEFAULT} or
 * {@code spring.profiles.default} in any property source overrides this.</p>
 *
 * @since 1.0.0
 */
@SpringBootApplication
@Component(DEPLOYMENT_BUNDLE_STANDALONE)
public class Application {

    /** Logs a warning that development profiles are not for production. */
    @Bean
    @Profile({PROFILE_STANDALONE, PROFILE_IN_MEMORY, "compose", "ide-to-compose"})
    ApplicationRunner developmentWarning() {
        return args -> LoggerFactory.getLogger(Application.class).warn(
                "DO NOT USE IN PRODUCTION. This development profile includes public credentials and enables Basic sign-in.");
    }

    /**
     * Application entry point.
     *
     * @param args command-line arguments passed to Spring Boot
     */
    public static void main(String[] args) {
        SpringApplication application = new SpringApplication(Application.class);
        application.setDefaultProperties(Map.of(AbstractEnvironment.DEFAULT_PROFILES_PROPERTY_NAME, PROFILE_STANDALONE));
        application.run(args);
    }

}
