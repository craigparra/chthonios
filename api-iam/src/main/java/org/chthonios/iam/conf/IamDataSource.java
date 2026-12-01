package org.chthonios.iam.conf;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;

import static org.chthonios.core.conf.Components.DATASOURCE_IAM;
import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAM;
import static org.chthonios.core.conf.Properties.IAM_DATASOURCE_PROPERTIES_PREFIX;

/**
 * <p>Contains Bean definitions for a {@link org.springframework.jdbc.core.JdbcTemplate} and
 * {@link javax.sql.DataSource} to be used with the IAM database</p>
 *
 * @since 1.0.0
 */
@Configuration
public class IamDataSource {

    /**
     * Creates the IAM {@link DataSource} configured from the {@code spring.datasource.iam.*} properties prefix.
     *
     * @return the IAM data source
     */
    @Bean(DATASOURCE_IAM)
    @ConfigurationProperties(prefix= IAM_DATASOURCE_PROPERTIES_PREFIX)
    public DataSource getDs() {
        return DataSourceBuilder.create().build();
    }

    /**
     * Creates a {@link JdbcTemplate} bound to the IAM {@link DataSource}.
     *
     * @param dataSource the IAM data source
     * @return a {@link JdbcTemplate} for executing SQL against the IAM database
     */
    @Bean(JDBC_TEMPLATE_IAM)
    public JdbcTemplate JdbcTemplate(@Qualifier(DATASOURCE_IAM) DataSource dataSource) {
        return new JdbcTemplate(dataSource);
    }
}
