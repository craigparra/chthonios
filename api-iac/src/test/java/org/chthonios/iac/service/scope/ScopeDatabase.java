package org.chthonios.iac.service.scope;

import java.util.List;
import java.util.UUID;
import org.chthonios.iac.conf.ScopeReadiness;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

/** A private random schema for each test invocation, including concurrent test runs. */
final class ScopeDatabase implements AutoCloseable {
    ScopeReadiness readiness;
    final JdbcTemplate jdbc;
    final TransactionTemplate tx;
    private final JdbcTemplate admin;
    private final String schema = "scope_" + UUID.randomUUID().toString().replace("-", "");
    private final boolean postgres;

    static List<String> engines() {
        if (System.getenv("SCOPE_TEST_JDBC_URL") == null && !Boolean.getBoolean("scope.acceptance"))
            return List.of("h2");
        for (String key : List.of("SCOPE_TEST_JDBC_URL","SCOPE_TEST_JDBC_USER","SCOPE_TEST_JDBC_PASSWORD")) {
            if (System.getenv(key) == null || System.getenv(key).isBlank())
                throw new IllegalStateException("Disposable PostgreSQL acceptance settings required");
        }
        return List.of("h2","postgres");
    }

    ScopeDatabase(String engine, boolean upgrade) {
        postgres = engine.equals("postgres");
        String url = postgres ? System.getenv("SCOPE_TEST_JDBC_URL") : "jdbc:h2:mem:" + schema + ";DB_CLOSE_DELAY=-1";
        String user = postgres ? System.getenv("SCOPE_TEST_JDBC_USER") : "sa";
        String password = postgres ? System.getenv("SCOPE_TEST_JDBC_PASSWORD") : "";
        var ds = new DriverManagerDataSource(url, user, password);
        admin = new JdbcTemplate(ds);
        admin.execute("create schema " + schema);
        var scoped = new DriverManagerDataSource(url, user, password);
        scoped.setSchema(postgres ? schema : schema.toUpperCase(java.util.Locale.ROOT));
        jdbc = new JdbcTemplate(scoped);
        readiness = new ScopeReadiness(jdbc,new ScopeLimits(),"scope-v1","service","tenant", "");
        tx = new TransactionTemplate(new DataSourceTransactionManager(scoped));
        try {
            var cfg = Flyway.configure().dataSource(scoped).defaultSchema(postgres ? schema : schema.toUpperCase(java.util.Locale.ROOT))
                    .locations("classpath:db/migration/iac/" + engine);
            if (upgrade) cfg.target("1.0.0.001").load().migrate();
            cfg.target("latest").load().migrate();
        } catch (RuntimeException e) {
            close();
            throw e;
        }
    }

    boolean hasInverseIndex() {
        String sql = postgres
                ? "select count(*) from pg_indexes where schemaname=? and indexname='scope_member_inverse'"
                : "select count(*) from information_schema.indexes where lower(index_schema)=? and lower(index_name)='scope_member_inverse'";
        return jdbc.queryForObject(sql, Integer.class, schema) == 1;
    }

    public void close() {
        admin.execute("drop schema " + schema + " cascade");
        if (!postgres) admin.execute("shutdown");
    }
}
