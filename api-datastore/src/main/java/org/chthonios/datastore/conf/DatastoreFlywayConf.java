package org.chthonios.datastore.conf;

import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;

import static org.chthonios.core.conf.Components.DATASOURCE_DATASTORE;
import static org.chthonios.core.conf.Components.FLYWAY_DATASTORE;
import static org.chthonios.core.conf.Properties.DATASTORE_FLYWAY_LOCATIONS;

/**
 * <p>Runs Flyway migrations on the database defined in {@link org.chthonios.datastore.conf.DatastoreDataSource}</p>
 *
 * @since 1.0.0
 */
@Configuration
public class DatastoreFlywayConf {

    @Autowired
    @Qualifier(DATASOURCE_DATASTORE)
    private DataSource defaultDbDatasource;

    @Value(DATASTORE_FLYWAY_LOCATIONS)
    private String locations;

    /**
     * Creates and configures a {@link Flyway} instance that applies SQL migrations
     * from the configured locations to the Datastore database.
     *
     * @return a configured {@link Flyway} instance ready to run migrations
     */
    @Bean(FLYWAY_DATASTORE)
    public Flyway migrateFlyway() {
        return Flyway.configure()
                .dataSource(defaultDbDatasource)
                .locations(locations)
                .load();
    }
}
