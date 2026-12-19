package org.chthonios.user.conf;

import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.time.Clock;

/** Configures the user database. */
@Configuration(proxyBeanMethods = false)
public class UserDatabase {
    /** Provides the user data source. */
    @Bean
    @ConfigurationProperties("spring.datasource.user")
    public DataSource userDatasource() {
        return DataSourceBuilder.create().build();
    }

    /** Migrates the user database, with scripts for H2 or PostgreSQL. */
    @Bean
    public Flyway userFlyway(@Qualifier("userDatasource") DataSource ds) throws SQLException {
        String dialect;
        try (var connection = ds.getConnection()) {
            dialect = switch (connection.getMetaData().getDatabaseProductName()) {
                case "H2" -> "h2";
                case "PostgreSQL" -> "postgres";
                default -> throw new IllegalStateException("Unsupported user database");
            };
        }
        var flyway = Flyway.configure().dataSource(ds)
                .table("user_schema_history")
                .locations("classpath:db/migration/user/" + dialect)
                .load();
        flyway.migrate();
        return flyway;
    }

    /** Provides database access once the migration has run. */
    @Bean
    @DependsOn("userFlyway")
    public JdbcTemplate userJdbcTemplate(@Qualifier("userDatasource") DataSource ds) {
        return new JdbcTemplate(ds);
    }

    /** Provides the user clock. */
    @Bean
    public Clock userClock() {
        return Clock.systemUTC();
    }
}
