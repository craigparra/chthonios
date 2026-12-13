package org.chthonios.iam.realm.user;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.DependsOn;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import static org.chthonios.core.conf.Components.IAM_FLYWAY_MIGRATIONS;
import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAM;

/**
 * Supplies the {@code db} source. It waits for the migrations so no realm can read a table before it exists.
 *
 * @since 1.0.0
 */
@Component
@DependsOn(IAM_FLYWAY_MIGRATIONS)
public class DbSourceFactory implements UserSourceFactory {

    private final JdbcTemplate jdbc;

    /**
     * @param jdbc the IAM database
     */
    public DbSourceFactory(@Qualifier(JDBC_TEMPLATE_IAM) JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String name() {
        return DbSource.NAME;
    }

    @Override
    public DbSource create(String realm) {
        return new DbSource(jdbc, realm);
    }
}
