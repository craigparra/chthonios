package org.chthonios.inbox.conf;

import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.util.concurrent.CancellationException;

/** Configures the inbox database. */
@Configuration(proxyBeanMethods = false)
public class InboxDatabase {
    @Value("${chthonios.service.inbox.stream.query-timeout-seconds:5}")
    private int queryTimeoutSeconds = 5;

    /** One scope per stream worker. Never change the shared template's timeout or cancel a pooled connection. */
    public static final class StreamQueries {
        private static final ScopedValue<StreamQueries> CURRENT = ScopedValue.newInstance();
        private volatile Statement latest;
        private volatile boolean cancelled;
        private Thread h2Deadline;

        /** Runs queries with the time limits of a stream. */
        public void run(Runnable action) {
            call(() -> {
                action.run();
                return null;
            });
        }

        /** Runs queries with the time limits of a stream and returns their result. */
        public <T> T call(ScopedValue.CallableOp<T, RuntimeException> action) {
            try {
                return ScopedValue.where(CURRENT, this).call(action);
            } finally {
                if (h2Deadline != null) h2Deadline.interrupt();
                latest = null;
            }
        }

        private void bind(Statement statement, int seconds) throws SQLException {
            int existing = statement.getQueryTimeout();
            latest = statement;
            if (cancelled) throw new CancellationException();
            if (existing > 0 && existing <= seconds) return;
            if ("H2".equals(statement.getConnection().getMetaData().getDatabaseProductName())) {
                // H2's setQueryTimeout would also affect the next borrower of this pooled connection.
                if (h2Deadline != null) h2Deadline.interrupt();
                h2Deadline = Thread.startVirtualThread(() -> {
                    try {
                        Thread.sleep(seconds * 1000L);
                        if (statement == latest && !statement.isClosed()) statement.cancel();
                    } catch (InterruptedException | SQLException closed) {
                        // The worker has finished or moved to another statement.
                    }
                });
            } else {
                statement.setQueryTimeout(seconds);
            }
        }

        /** Cancels the running query, or interrupts the worker when there is none. */
        public void cancel(Thread worker) {
            cancelled = true;
            var statement = latest;
            try {
                // Interrupting a PostgreSQL socket can strand the server-side statement and break rollback.
                if (statement != null && !statement.isClosed()) {
                    statement.cancel();
                    return;
                }
            } catch (SQLException failed) {
                // The statement deadline remains in force if cancellation races with execution.
                return;
            }
            worker.interrupt();
        }
    }

    /** Provides the inbox data source. */
    @Bean
    @ConfigurationProperties("spring.datasource.inbox")
    public DataSource inboxDatasource() {
        return DataSourceBuilder.create().build();
    }

    /** Migrates the inbox database, with scripts for H2 or PostgreSQL. */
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

    /** Provides database access that applies the limits of stream queries. */
    @Bean
    @DependsOn("inboxFlyway")
    public JdbcTemplate inboxJdbcTemplate(@Qualifier("inboxDatasource") DataSource ds) {
        if (queryTimeoutSeconds < 1) throw new IllegalArgumentException("Invalid inbox stream query timeout");
        return new JdbcTemplate(ds) {
            @Override protected void applyStatementSettings(Statement statement) throws SQLException {
                super.applyStatementSettings(statement);
                if (StreamQueries.CURRENT.isBound()) StreamQueries.CURRENT.get().bind(statement, queryTimeoutSeconds);
            }
        };
    }

    /** Provides the inbox clock. */
    @Bean
    public Clock inboxClock() {
        return Clock.systemUTC();
    }
}
