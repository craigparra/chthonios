package org.chthonios.datastore.conf;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;

import static org.chthonios.core.conf.Components.DATASOURCE_DATASTORE;
import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_DATASTORE;
import static org.chthonios.core.conf.Properties.DATASTORE_DATASOURCE_PROPERTIES_PREFIX;

/**
 * <p>Contains Bean definitions for a {@link org.springframework.jdbc.core.JdbcTemplate} and
 * {@link javax.sql.DataSource} to be used with the Datastore database</p>
 *
 * @since 1.0.0
 */
@Configuration
public class DatastoreDataSource {

    /**
     * Creates and configures the {@link DataSource} for the Datastore database, populated via
     * {@code spring.datasource.datastore.*} configuration properties.
     *
     * @return a fully configured {@link DataSource} instance
     */
    @Bean(DATASOURCE_DATASTORE)
    @ConfigurationProperties(prefix = DATASTORE_DATASOURCE_PROPERTIES_PREFIX)
    public DataSource devDS() {
        return DataSourceBuilder.create().build();
    }

    /**
     * Creates a {@link JdbcTemplate} backed by the Datastore {@link DataSource}.
     *
     * @param dataSource the Datastore data source injected by qualifier
     * @return a {@link JdbcTemplate} configured for the Datastore database
     */
    @Bean(JDBC_TEMPLATE_DATASTORE)
    public JdbcTemplate JdbcTemplate(@Qualifier(DATASOURCE_DATASTORE) DataSource dataSource) {
        return new JdbcTemplate(dataSource);
    }
}
