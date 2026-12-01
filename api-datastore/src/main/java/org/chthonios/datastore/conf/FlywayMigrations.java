package org.chthonios.datastore.conf;

import jakarta.annotation.PostConstruct;
import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import static org.chthonios.core.conf.Components.FLYWAY_DATASTORE;
import static org.chthonios.core.conf.Components.DATASTORE_FLYWAY_MIGRATIONS;

/**
 * Configuration for migrating the database with Flyway
 *
 * @since 1.0.0
 * */
@Component(DATASTORE_FLYWAY_MIGRATIONS)
class FlywayMigrations {

    @Autowired
    @Qualifier(FLYWAY_DATASTORE)
    Flyway flyway;

    /**
     * Runs Flyway database migrations on application startup.
     * Invoked automatically by Spring after the bean is fully initialised.
     */
    @PostConstruct
    public void migrateFlyway() {
        flyway.migrate();
    }
}
