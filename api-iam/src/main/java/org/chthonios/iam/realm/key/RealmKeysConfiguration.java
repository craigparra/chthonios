package org.chthonios.iam.realm.key;

import org.chthonios.iam.realm.RealmProperties;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;

import static org.chthonios.core.conf.Components.IAM_FLYWAY_MIGRATIONS;
import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAM;
import static org.chthonios.core.conf.Properties.IAM_KEYS_PASSPHRASE;

/**
 * Supplies the realms' signing keys. It waits for the migrations so no realm can read the keys before their table
 * exists.
 *
 * @since 1.0.0
 */
@Configuration
public class RealmKeysConfiguration {

    /**
     * @param jdbc       the IAM database
     * @param passphrase what private keys are encrypted with
     * @param properties the realm settings, for how long a token may need its key
     * @return every realm's signing keys
     */
    @Bean
    @DependsOn(IAM_FLYWAY_MIGRATIONS)
    public RealmKeys realmKeys(@Qualifier(JDBC_TEMPLATE_IAM) JdbcTemplate jdbc,
                               @Value(IAM_KEYS_PASSPHRASE) String passphrase, RealmProperties properties) {
        return new RealmKeys(jdbc, passphrase, properties.accessTokenTtl(), Clock.systemUTC());
    }
}
