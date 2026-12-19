package org.chthonios.user.directory.ldap;

import org.chthonios.user.spi.DirectorySourceFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.ldap.autoconfigure.LdapProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.ldap.core.support.LdapContextSource;
import org.springframework.util.ObjectUtils;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * Supplies the {@code ldap} directory source type from the directory settings under {@code chthonios.adapter.ldap}.
 * The directory is taken to be Active Directory unless {@code chthonios.adapter.ldap.active-directory} says otherwise.
 *
 * @since 1.0.0
 */
@AutoConfiguration
public class LdapDirectoryConfiguration {

    static final String PROPERTIES = "userDirectoryLdapProperties";
    static final String CONTEXT_SOURCE = "userDirectoryLdapContextSource";
    // IAM's own default (Properties.IAM_AD_GROUP_BASE), so that both read groups from the same place.
    static final String DEFAULT_GROUP_BASE = "ou=groups,dc=dev,dc=chthonios,dc=org";

    /** Provides the LDAP settings of the user directory. */
    @Bean(name = PROPERTIES, defaultCandidate = false)
    @ConfigurationProperties(prefix = "chthonios.adapter.ldap")
    LdapProperties userDirectoryLdapProperties() {
        return new LdapProperties();
    }

    /** Provides the LDAP connection of the user directory. */
    @Bean(name = CONTEXT_SOURCE, defaultCandidate = false)
    LdapContextSource userDirectoryLdapContextSource(@Qualifier(PROPERTIES) LdapProperties properties,
                                                     Environment environment) {
        LdapContextSource source = new LdapContextSource();
        source.setUserDn(properties.getUsername());
        source.setPassword(properties.getPassword());
        source.setBase(properties.getBase());
        source.setUrls(ObjectUtils.isEmpty(properties.getUrls())
                ? new String[] {"ldap://localhost:" + environment.getProperty("local.ldap.port", Integer.class, 389)}
                : properties.getUrls());
        source.setBaseEnvironmentProperties(Collections.unmodifiableMap(properties.getBaseEnvironment()));
        return source;
    }

    /** Provides the directory source factory for LDAP. Sources inherit the shared LDAP settings. */
    @Bean
    DirectorySourceFactory ldapDirectoryFactory(@Qualifier(CONTEXT_SOURCE) LdapContextSource shared,
                                                @Qualifier(PROPERTIES) LdapProperties properties,
                                                Environment environment) {
        Map<String, String> defaults = new HashMap<>();
        put(defaults, "user-bases", environment.getProperty("chthonios.adapter.ldap.user.searchbase"));
        put(defaults, "group-base", environment.getProperty("chthonios.adapter.ldap.group.searchbase",
                DEFAULT_GROUP_BASE));
        put(defaults, "user-field", environment.getProperty("chthonios.adapter.ldap.user.searchfield"));
        boolean activeDirectory = environment.getProperty("chthonios.adapter.ldap.active-directory", Boolean.class,
                environment.acceptsProfiles(Profiles.of("!standalone & !in-memory")));
        return new LdapDirectoryFactory(shared, properties.getBaseEnvironment(), activeDirectory, defaults);
    }

    private static void put(Map<String, String> map, String key, String value) {
        if (value != null && !value.isBlank()) {
            map.put(key, value);
        }
    }
}
