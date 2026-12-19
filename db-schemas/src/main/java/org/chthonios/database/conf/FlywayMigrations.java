package org.chthonios.database.conf;

import jakarta.annotation.PostConstruct;
import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;
import java.util.Map;

import static org.chthonios.core.conf.Components.DATASOURCE_DEFAULTDB;
import static org.chthonios.core.conf.Properties.*;
import static java.util.Map.entry;

/**
 *  Flyway database migration configuration.
 *
 * @since 1.0.0
 */

@Configuration
public class FlywayMigrations {

    @Value(DATABASE_DEFAULTDB_FLYWAY_LOCATIONS) private String locations;
    @Value(DATABASE_DATASTORE_PASSWORD_BLUE) private String storePasswordBlue;
    @Value(DATABASE_DATASTORE_PASSWORD_GREEN) private String storePasswordGreen;
    @Value(DATABASE_IAC_PASSWORD_BLUE) private String iacPasswordBlue;
    @Value(DATABASE_IAC_PASSWORD_GREEN) private String iacPasswordGreen;
    @Value(DATABASE_IAM_PASSWORD_BLUE) private String iamPasswordBlue;
    @Value(DATABASE_IAM_PASSWORD_GREEN) private String iamPasswordGreen;
    @Value(DATABASE_INBOX_PASSWORD_BLUE) private String inboxPasswordBlue;
    @Value(DATABASE_INBOX_PASSWORD_GREEN) private String inboxPasswordGreen;
    @Value(DATABASE_USER_PASSWORD_BLUE) private String userPasswordBlue;
    @Value(DATABASE_USER_PASSWORD_GREEN) private String userPasswordGreen;
    @Value(DATABASE_NOTIFY_PASSWORD_BLUE) private String notifyPasswordBlue;
    @Value(DATABASE_NOTIFY_PASSWORD_GREEN) private String notifyPasswordGreen;

    @Autowired
    @Qualifier(DATASOURCE_DEFAULTDB)
    private DataSource defaultDbDataSource;

    /**
     * Executes Flyway database migrations after the bean is initialised.
     *
     * <p>Configures Flyway with the default datasource, migration script locations, and all
     * schema-user placeholder passwords before calling {@link Flyway#migrate()}.</p>
     */
    @PostConstruct
    public void migrateFlyway() {
        Flyway flyway = Flyway.configure()
                .dataSource(defaultDbDataSource)
                .locations(locations)
                .placeholders(Map.ofEntries(
                        entry( "datastore.password.blue", storePasswordBlue),
                        entry("datastore.password.green", storePasswordGreen),
                        entry("iam.password.blue", iamPasswordBlue),
                        entry("iam.password.green", iamPasswordGreen),
                        entry("iac.password.blue", iacPasswordBlue),
                        entry("iac.password.green", iacPasswordGreen),
                        entry("inbox.password.blue", inboxPasswordBlue),
                        entry("inbox.password.green", inboxPasswordGreen),
                        entry("user.password.blue", userPasswordBlue),
                        entry("user.password.green", userPasswordGreen),
                        entry("notify.password.blue", notifyPasswordBlue),
                        entry("notify.password.green", notifyPasswordGreen)
                ))
                .load();
        flyway.migrate();
    }
}

