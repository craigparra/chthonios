package org.chthonios.iam.realm.user;

import org.chthonios.iam.realm.user.LdapSource.Settings;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ldap.autoconfigure.LdapProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.ldap.core.support.LdapContextSource;

import javax.naming.Context;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.chthonios.core.conf.Components.IAM_LDAP_CONTEXT_SOURCE_ALT;
import static org.chthonios.core.conf.Properties.IAM_AD_GROUP_BASE;
import static org.chthonios.core.conf.Properties.IAM_AD_GROUP_SEARCH_FIELD;
import static org.chthonios.core.conf.Properties.IAM_AD_USER_BASE;
import static org.chthonios.core.conf.Properties.IAM_AD_USER_BASE_PRIV;
import static org.chthonios.core.conf.Properties.IAM_AD_USER_BASE_SVC;
import static org.chthonios.core.conf.Properties.IAM_AD_USER_SEARCH_FIELD;
import static org.chthonios.core.conf.Properties.IAM_LDAP_PROPERTIES;
import static org.chthonios.core.conf.Properties.PROFILE_NOT_EMBEDDED;

/**
 * Supplies the {@code ldap} source from the directory settings under {@code chthonios.adapter.ldap}. The directory is
 * taken to be Active Directory unless it is the embedded one, or {@code chthonios.adapter.ldap.active-directory} says
 * otherwise.
 *
 * @since 1.0.0
 */
@Configuration
public class LdapSourceConf {

    private static final String ACTIVE_DIRECTORY = "chthonios.adapter.ldap.active-directory";
    private static final String TIMEOUT_MILLIS = "5000";

    /**
     * @param shared             the context source of the older sign-in paths, which is left as it is
     * @param properties         the settings {@code shared} was made from
     * @param environment        says whether the directory is Active Directory
     * @param userBase           where people are found
     * @param privilegedUserBase where privileged users are found
     * @param serviceAccountBase where service accounts are found
     * @param userField          the attribute that holds the username
     * @param groupBase          where groups are found
     * @param memberField        the group attribute that lists members
     * @return the factory of the {@code ldap} source
     */
    @Bean
    UserSourceFactory ldapSourceFactory(@Qualifier(IAM_LDAP_CONTEXT_SOURCE_ALT) LdapContextSource shared,
                                        @Qualifier(IAM_LDAP_PROPERTIES) LdapProperties properties,
                                        Environment environment,
                                        @Value(IAM_AD_USER_BASE) String userBase,
                                        @Value(IAM_AD_USER_BASE_PRIV) String privilegedUserBase,
                                        @Value(IAM_AD_USER_BASE_SVC) String serviceAccountBase,
                                        @Value(IAM_AD_USER_SEARCH_FIELD) String userField,
                                        @Value(IAM_AD_GROUP_BASE) String groupBase,
                                        @Value(IAM_AD_GROUP_SEARCH_FIELD) String memberField) {
        boolean activeDirectory = environment.getProperty(ACTIVE_DIRECTORY, Boolean.class,
                environment.acceptsProfiles(Profiles.of(PROFILE_NOT_EMBEDDED)));
        // Every realm sees the same directory, so one source serves them all.
        LdapSource source = new LdapSource(withTimeouts(shared, properties.getBaseEnvironment()),
                new Settings(List.of(userBase, privilegedUserBase), serviceAccountBase, userField, groupBase,
                        memberField, activeDirectory));
        return new UserSourceFactory() {
            @Override
            public String name() {
                return LdapSource.NAME;
            }

            @Override
            public UserSource create(String realm) {
                return source;
            }
        };
    }

    private static LdapContextSource withTimeouts(LdapContextSource shared, Map<String, String> baseEnvironment) {
        Map<String, Object> environment = new HashMap<>(baseEnvironment);
        environment.put("com.sun.jndi.ldap.connect.timeout", TIMEOUT_MILLIS);
        environment.put("com.sun.jndi.ldap.read.timeout", TIMEOUT_MILLIS);
        environment.put(Context.REFERRAL, "ignore");
        LdapContextSource copy = new LdapContextSource();
        copy.setUrls(shared.getUrls());
        copy.setBase(shared.getBaseLdapPathAsString());
        copy.setUserDn(shared.getUserDn());
        copy.setPassword(shared.getPassword());
        copy.setBaseEnvironmentProperties(environment);
        copy.afterPropertiesSet();
        return copy;
    }
}
