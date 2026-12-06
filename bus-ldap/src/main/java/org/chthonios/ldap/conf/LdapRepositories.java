package org.chthonios.ldap.conf;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.config.ConfigurableBeanFactory;
import org.springframework.boot.ldap.autoconfigure.LdapProperties;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Scope;
import org.springframework.core.env.Environment;
import org.springframework.ldap.core.LdapTemplate;
import org.springframework.ldap.core.support.BaseLdapPathContextSource;
import org.springframework.ldap.core.support.LdapContextSource;
import org.springframework.util.ObjectUtils;

import javax.naming.directory.DirContext;

import static org.chthonios.core.conf.Components.*;
import static org.chthonios.core.conf.Properties.LDAP_PROPERTIES_PREFIX;

/**
 *  LDAP directory services configured for use on the bus.
 *
 * @since 1.0.0
 */
@Configuration (LDAP_REPOSITORIES)
public class LdapRepositories {

    @Autowired
    private Environment environment;

    /**
     * Creates a {@link LdapTemplate} Spring bean backed by the LDAP context source.
     *
     * @param contextSource the primary LDAP context source
     * @return a configured {@link LdapTemplate} instance
     */
    @Bean
    LdapTemplate ldapTemplate(@Qualifier(LDAP_CONTEXT_SOURCE_ALT) LdapContextSource contextSource) {
        return new LdapTemplate(contextSource);
    }

    /**
     * Creates a {@link LdapProperties} Spring bean bound to the LDAP configuration prefix.
     *
     * @return a {@link LdapProperties} instance populated from application properties
     */
    @Bean(name = LDAP_PROPERTIES_ALT, defaultCandidate = false)
    @ConfigurationProperties(prefix = LDAP_PROPERTIES_PREFIX)
    LdapProperties ldapProperties() {
        return new LdapProperties();
    }

    /**
     * Creates the primary {@link LdapContextSource} Spring bean used to connect to the
     * LDAP directory service.
     *
     * @param ldapProperties the LDAP connection properties
     * @return a configured {@link LdapContextSource} instance
     */
    @Bean(name = LDAP_CONTEXT_SOURCE_ALT)
    LdapContextSource contextSource(@Qualifier(LDAP_PROPERTIES_ALT) LdapProperties ldapProperties) {
        LdapContextSource source = new LdapContextSource();
        source.setUserDn(ldapProperties.getUsername());
        source.setPassword(ldapProperties.getPassword());
        source.setUrls(determineUrls(ldapProperties));
        source.setReferral("follow");
        return source;
    }

    /**
     * Creates a prototype-scoped {@link DirContext} Spring bean for read-only LDAP directory access.
     *
     * @param contextSource the base LDAP path context source
     * @return a read-only {@link DirContext} instance
     */
    @Bean(name = LDAP_CONTEXT)
    @Scope(value = ConfigurableBeanFactory.SCOPE_PROTOTYPE)
    DirContext dirContext(@Qualifier(LDAP_CONTEXT_SOURCE_ALT) BaseLdapPathContextSource contextSource) {
        return contextSource.getReadOnlyContext();
    }

    /**
     * Resolves the LDAP URLs to connect to: the configured URLs if present, otherwise
     * {@code ldap://localhost} on the embedded server's {@code local.ldap.port} (or 389).
     *
     * <p>Replaces {@code LdapProperties.determineUrls(Environment)}, removed in Spring Boot 4.2.</p>
     *
     * @param ldapProperties the LDAP connection properties
     * @return the LDAP URLs
     */
    private String[] determineUrls(LdapProperties ldapProperties) {
        if (!ObjectUtils.isEmpty(ldapProperties.getUrls())) {
            return ldapProperties.getUrls();
        }
        return new String[] {"ldap://localhost:" + this.environment.getProperty("local.ldap.port", Integer.class, 389)};
    }
}
