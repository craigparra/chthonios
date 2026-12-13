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
     * @param properties the realm settings
     * @param factories  the suppliers of the sources a realm may name besides {@code file}
     * @param iamAudience the audience of IAM, for the shipped grants
     * @param iacAudience the audience of IAC, for the shipped grants
     * @return every realm this instance serves
     */
    @Bean
    public Realms realms(RealmProperties properties, ObjectProvider<UserSourceFactory> factories,
                         @Value(AUDIENCE_IAM) String iamAudience, @Value(AUDIENCE_IAC) String iacAudience) {
        return new RealmFactory(properties, factories.orderedStream().toList(), iamAudience, iacAudience).build();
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
