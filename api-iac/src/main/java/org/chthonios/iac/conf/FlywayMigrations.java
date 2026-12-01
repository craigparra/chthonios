package org.chthonios.iac.conf;

import jakarta.annotation.PostConstruct;
import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import static org.chthonios.core.conf.Components.FLYWAY_IAC;
import static org.chthonios.core.conf.Components.IAC_FLYWAY_MIGRATIONS;

/**
 * Configuration for migrating the database with Flyway
 *
 * @since 1.0.0
 * */
@Component(IAC_FLYWAY_MIGRATIONS)
class FlywayMigrations {

    @Autowired
    @Qualifier(FLYWAY_IAC)
    Flyway flyway;

    /**
     * Executes all pending Flyway migrations against the IAC database after the Spring context
     * is initialised.
     */
    @PostConstruct
    public void migrateFlyway() {
        flyway.migrate();
    }
}
