package org.chthonios.notify.conf;

import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.time.Clock;

/** Configures the notification database. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(NotifySettings.class)
public class NotifyDatabase {
    /** Provides the notification data source. */
    @Bean
    @ConfigurationProperties("spring.datasource.notify")
    public DataSource notifyDatasource() {
        return DataSourceBuilder.create().build();
    }

    /** Migrates the notification database, with scripts for H2 or PostgreSQL. */
    @Bean
    public Flyway notifyFlyway(@Qualifier("notifyDatasource") DataSource ds) throws SQLException {
        String dialect;
        try (var connection = ds.getConnection()) {
            dialect = switch (connection.getMetaData().getDatabaseProductName()) {
                case "H2" -> "h2";
                case "PostgreSQL" -> "postgres";
                default -> throw new IllegalStateException("Unsupported notify database");
            };
        }
        var flyway = Flyway.configure().dataSource(ds)
                .table("notify_schema_history")
                .locations("classpath:db/migration/notify/" + dialect)
                .load();
        flyway.migrate();
        return flyway;
    }

    /** Provides database access once the migration has run. */
    @Bean
    @DependsOn("notifyFlyway")
    public JdbcTemplate notifyJdbcTemplate(@Qualifier("notifyDatasource") DataSource ds) {
        return new JdbcTemplate(ds);
    }

    /** Provides the notification clock. */
    @Bean
    public Clock notifyClock() {
        return Clock.systemUTC();
    }
}
