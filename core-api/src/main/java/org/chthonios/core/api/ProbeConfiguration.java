package org.chthonios.core.api;

import org.chthonios.core.sdk.Ready;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.context.annotation.PropertySource;

/** Configures management probes shared by Chthonios HTTP applications. */
@Configuration(proxyBeanMethods = false)
@PropertySource("classpath:chthonios-management.properties")
public class ProbeConfiguration {

    @Bean
    HealthIndicator chthoniosReady(Ready ready) {
        return () -> ready.isReady() ? Health.up().build() : Health.outOfService().build();
    }

    @Bean
    @Profile("health-transport")
    HealthIndicator chthoniosTransport(org.chthonios.core.sdk.Health client) {
        return () -> {
            try {
                return "Ok".equals(client.health().getBody()) ? Health.up().build() : Health.down().build();
            } catch (Exception ex) {
                return Health.down(ex).build();
            }
        };
    }
}
