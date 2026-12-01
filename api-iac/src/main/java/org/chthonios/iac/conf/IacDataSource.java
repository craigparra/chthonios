package org.chthonios.iac.conf;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;

import static org.chthonios.core.conf.Components.DATASOURCE_IAC;
import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAC;
import static org.chthonios.core.conf.Properties.IAC_DATASOURCE_PROPERTIES_PREFIX;

/**
 * <p>Contains Bean definitions for a {@link org.springframework.jdbc.core.JdbcTemplate} and
 * {@link javax.sql.DataSource} to be used with the IAC database</p>
 *
 * @since 1.0.0
 */
@Configuration
public class IacDataSource {

    /**
     * Produces the IAC {@link DataSource} bean, configured from properties prefixed with
     * the IAC datasource properties prefix.
     *
     * @return a fully configured {@link DataSource}
     */
    @Bean(DATASOURCE_IAC)
    @ConfigurationProperties(prefix = IAC_DATASOURCE_PROPERTIES_PREFIX)
    public DataSource getDs() {
        return DataSourceBuilder.create().build();
    }

    /**
     * Produces the IAC {@link JdbcTemplate} bean wrapping the IAC data source.
     *
     * @param dataSource the IAC {@link DataSource} bean
     * @return a configured {@link JdbcTemplate}
     */
    @Bean(JDBC_TEMPLATE_IAC)
    public JdbcTemplate JdbcTemplate(@Qualifier(DATASOURCE_IAC) DataSource dataSource) {
        return new JdbcTemplate(dataSource);
    }

}
