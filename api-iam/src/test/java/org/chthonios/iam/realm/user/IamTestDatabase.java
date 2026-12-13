package org.chthonios.iam.realm.user;

import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;

import java.util.UUID;

/** Makes a private in-memory H2 database and migrates it with the scripts IAM ships. */
public final class IamTestDatabase {

    public static final String LOCATION = "classpath:db/migration/iam/h2";

    private IamTestDatabase() {
    }

    public static HikariDataSource empty() {
        HikariDataSource dataSource = new HikariDataSource();
        dataSource.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        dataSource.setUsername("sa");
        dataSource.setPassword("sa");
        dataSource.setMaximumPoolSize(2);
        dataSource.setConnectionTimeout(1000);
        return dataSource;
    }

    public static HikariDataSource migrated() {
        HikariDataSource dataSource = empty();
        Flyway.configure().dataSource(dataSource).locations(LOCATION).load().migrate();
        return dataSource;
    }
}
