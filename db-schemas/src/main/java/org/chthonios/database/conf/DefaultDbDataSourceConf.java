package org.chthonios.database.conf;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import static org.chthonios.core.conf.Components.DATASOURCE_DEFAULTDB;
import static org.chthonios.core.conf.Properties.*;

/**
 *  DefaultDB (master) datasource configuration.
 *
 * @since 1.0.0
 */

@Configuration
public class DefaultDbDataSourceConf {

    /**
     * Creates and returns the default (master) Postgres {@link javax.sql.DataSource}.
     *
     * <p>Properties are bound from the {@code spring.datasource.defaultdb} prefix.</p>
     *
     * @return the configured default datasource
     */
    @Bean(DATASOURCE_DEFAULTDB)
    @ConfigurationProperties(prefix = DATABASE_DEFAULTDB_PREFIX)
    public javax.sql.DataSource postgresDS() {
        return DataSourceBuilder.create().build();
    }
}
