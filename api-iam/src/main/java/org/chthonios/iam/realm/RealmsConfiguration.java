package org.chthonios.iam.realm;

import org.chthonios.iam.realm.access.AccessService;
import org.chthonios.iam.realm.user.GroupService;
import org.chthonios.iam.realm.user.UserSourceFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import static org.chthonios.core.conf.Properties.AUDIENCE_IAC;
import static org.chthonios.core.conf.Properties.AUDIENCE_IAM;

/**
 * Builds the realms at start-up, so a mistake in their settings stops IAM from starting.
 *
 * @since 1.0.0
 */
@Configuration
@EnableConfigurationProperties(RealmProperties.class)
public class RealmsConfiguration {

    /**
     * @param iamAudience the audience of IAM
     * @param iacAudience the audience of IAC
     * @return what the default realm's users are granted unless its settings say otherwise
     */
    @Bean
    public ShippedGrants shippedGrants(@Value(AUDIENCE_IAM) String iamAudience,
                                       @Value(AUDIENCE_IAC) String iacAudience) {
        return new ShippedGrants(iamAudience, iacAudience);
    }

    /**
     * @param properties the realm settings
     * @param factories  the suppliers of the sources a realm may name besides {@code file}
     * @param shipped    the default realm's grants when its settings hold none
     * @return every realm this instance serves
     */
    @Bean
    public Realms realms(RealmProperties properties, ObjectProvider<UserSourceFactory> factories,
                         ShippedGrants shipped) {
        return new RealmFactory(properties, factories.orderedStream().toList(), shipped).build();
    }

    /**
     * @param properties the realm settings, for how long groups are kept
     * @return the finder of users' groups
     */
    @Bean
    public GroupService groupService(RealmProperties properties) {
        return new GroupService(properties.groupsCacheTtl(), GroupService.DEFAULT_MAX_GROUP_NAMES);
    }

    /**
     * @param groups the finder of users' groups
     * @return the decider of tokens' audiences and scopes
     */
    @Bean
    public AccessService accessService(GroupService groups) {
        return new AccessService(groups);
    }
}
