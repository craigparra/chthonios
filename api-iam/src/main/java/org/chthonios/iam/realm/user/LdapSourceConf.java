package org.chthonios.iam.realm.user;

import org.chthonios.iam.realm.user.LdapSource.Settings;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.ldap.autoconfigure.LdapProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.ldap.core.support.LdapContextSource;
import org.springframework.util.ObjectUtils;

import javax.naming.Context;
import java.util.Collections;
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
import static org.chthonios.core.conf.Properties.LDAP_PROPERTIES_PREFIX;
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

    /** Provides IAM's LDAP connection settings. */
    @Bean(name = IAM_LDAP_PROPERTIES, defaultCandidate = false)
    @ConfigurationProperties(prefix = LDAP_PROPERTIES_PREFIX)
    LdapProperties ldapPropertiesIam() {
        return new LdapProperties();
    }

    /**
     * Creates the primary {@link LdapContextSource} for Active Directory, configured from the
     * application's LDAP properties.
     *
     * @param ldapProperties LDAP connection properties (URL, base, bind DN, password)
     * @param environment    the Spring environment used to resolve URL placeholders
     * @return a configured {@link LdapContextSource}
     */
    @Bean(IAM_LDAP_CONTEXT_SOURCE_ALT)
    LdapContextSource contextSourceTarget(@Qualifier(IAM_LDAP_PROPERTIES) LdapProperties ldapProperties,
                                          Environment environment) {
        LdapContextSource source = new LdapContextSource();
        source.setUserDn(ldapProperties.getUsername());
        source.setPassword(ldapProperties.getPassword());
        source.setBase(ldapProperties.getBase());
        source.setUrls(determineUrls(ldapProperties, environment));
        source.setBaseEnvironmentProperties(Collections.unmodifiableMap(ldapProperties.getBaseEnvironment()));
        return source;
    }

    /**
     * Resolves the LDAP URLs to connect to: the configured URLs if present, otherwise
     * {@code ldap://localhost} on the embedded server's {@code local.ldap.port} (or 389).
     *
     * <p>Replaces {@code LdapProperties.determineUrls(Environment)}, removed in Spring Boot 4.2.</p>
     *
     * @param ldapProperties the LDAP connection properties
     * @param environment    the Spring environment holding {@code local.ldap.port}
     * @return the LDAP URLs
     */
    private static String[] determineUrls(LdapProperties ldapProperties, Environment environment) {
        if (!ObjectUtils.isEmpty(ldapProperties.getUrls())) {
            return ldapProperties.getUrls();
        }
        return new String[] {"ldap://localhost:" + environment.getProperty("local.ldap.port", Integer.class, 389)};
    }

    /**
     * @param shared             the context source shared by IAM realms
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
