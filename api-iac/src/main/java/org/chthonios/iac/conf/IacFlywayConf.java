package org.chthonios.iac.conf;

import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;

import static org.chthonios.core.conf.Components.DATASOURCE_IAC;
import static org.chthonios.core.conf.Components.FLYWAY_IAC;
import static org.chthonios.core.conf.Properties.IAC_FLYWAY_LOCATIONS;

/**
 * <p>Runs Flyway migrations on the database defined in {@link IacDataSource}</p>
 *
 * @since 1.0.0
 */
@Configuration
public class IacFlywayConf {

    @Autowired
    @Qualifier(DATASOURCE_IAC)
    private DataSource dataSource;

    @Value(IAC_FLYWAY_LOCATIONS)
    private String locations;

    /**
     * Produces the Flyway bean configured for the IAC data source, loading migration scripts
     * from the configured classpath locations.
     *
     * @return a configured and loaded {@link Flyway} instance
     */
    @Bean(FLYWAY_IAC)
    public Flyway migrateFlyway() {
        return Flyway.configure()
                .dataSource(dataSource)
                .locations(locations)
                .load();
    }
}
