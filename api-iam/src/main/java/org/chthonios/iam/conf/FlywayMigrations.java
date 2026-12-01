package org.chthonios.iam.conf;

import jakarta.annotation.PostConstruct;
import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import static org.chthonios.core.conf.Components.FLYWAY_IAM;
import static org.chthonios.core.conf.Components.IAM_FLYWAY_MIGRATIONS;

/**
 * Applies pending Flyway database migrations against the IAM data source at application startup.
 * Triggered via {@link jakarta.annotation.PostConstruct} after all Spring beans are initialised.
 *
 * @since 1.0.0
 */
@Component(IAM_FLYWAY_MIGRATIONS)
class FlywayMigrations {

    @Autowired
    @Qualifier(FLYWAY_IAM)
    Flyway flyway;

    /**
     * Executes all pending Flyway migrations against the IAM database immediately after the bean is created.
     */
    @PostConstruct
    public void migrateFlyway() {
        flyway.migrate();
    }
}
