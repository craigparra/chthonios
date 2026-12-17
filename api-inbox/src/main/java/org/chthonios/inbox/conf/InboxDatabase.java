package org.chthonios.inbox.conf;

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

@Configuration(proxyBeanMethods = false)
public class InboxDatabase {
    @Bean
    @ConfigurationProperties("spring.datasource.inbox")
    public DataSource inboxDatasource() {
        return DataSourceBuilder.create().build();
    }

    @Bean
    public Flyway inboxFlyway(@Qualifier("inboxDatasource") DataSource ds) throws SQLException {
        String dialect;
        try (var connection = ds.getConnection()) {
            dialect = switch (connection.getMetaData().getDatabaseProductName()) {
                case "H2" -> "h2";
                case "PostgreSQL" -> "postgres";
                default -> throw new IllegalStateException("Unsupported inbox database");
            };
        }
        var flyway = Flyway.configure().dataSource(ds)
                .table("inbox_schema_history")
                .locations("classpath:db/migration/inbox/" + dialect)
                .load();
        flyway.migrate();
        return flyway;
    }

    @Bean
    @DependsOn("inboxFlyway")
    public JdbcTemplate inboxJdbcTemplate(@Qualifier("inboxDatasource") DataSource ds) {
        return new JdbcTemplate(ds);
    }

    @Bean
    public Clock inboxClock() {
        return Clock.systemUTC();
    }
}
