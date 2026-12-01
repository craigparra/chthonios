package org.chthonios.iam.conf;

import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;

import static org.chthonios.core.conf.Components.DATASOURCE_IAM;
import static org.chthonios.core.conf.Components.FLYWAY_IAM;
import static org.chthonios.core.conf.Properties.IAM_FLYWAY_LOCATIONS;

/**
 * <p>Runs Flyway migrations on the database defined in {@link IamDataSource}</p>
 *
 * @since 1.0.0
 */
@Configuration
public class IamFlywayConf {

    @Autowired
    @Qualifier(DATASOURCE_IAM)
    private DataSource dataSource;

    @Value(IAM_FLYWAY_LOCATIONS)
    private String locations;

    /**
     * Creates a {@link Flyway} instance configured with the IAM data source and migration script locations.
     * The {@link Flyway} bean is consumed by {@link FlywayMigrations} at startup to apply pending migrations.
     *
     * @return a configured {@link Flyway} ready for migration
     */
    @Bean(FLYWAY_IAM)
    public Flyway flyway() {
        return Flyway.configure()
                .dataSource(dataSource)
                .locations(locations)
                .load();
    }
}
