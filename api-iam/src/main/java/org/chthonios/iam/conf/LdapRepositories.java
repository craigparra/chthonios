package org.chthonios.iam.conf;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.config.ConfigurableBeanFactory;
import org.springframework.boot.ldap.autoconfigure.LdapProperties;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;
import org.springframework.ldap.core.LdapTemplate;
import org.springframework.ldap.core.support.BaseLdapPathContextSource;
import org.springframework.ldap.core.support.LdapContextSource;
import org.springframework.util.ObjectUtils;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.ldap.LdapBindAuthenticationManagerFactory;
import org.springframework.security.ldap.authentication.ad.DefaultActiveDirectoryAuthoritiesPopulator;
import org.springframework.security.ldap.userdetails.DefaultLdapAuthoritiesPopulator;
import org.springframework.security.ldap.userdetails.LdapAuthoritiesPopulator;

import javax.naming.directory.DirContext;
import java.util.Collections;

import static org.chthonios.core.conf.Components.*;
import static org.chthonios.core.conf.Properties.*;

/**
 * <p>Defines an {@link org.springframework.security.authentication.AuthenticationManager} for the base, privileged and
 * service-account LDAP userbases</p>
 *
 * @since 1.0.0
 */
@Configuration (IAM_LDAP_REPOSITORIES)
public class LdapRepositories {

    @Value(IAM_AD_DEBUG)
    public boolean adDebug;
    @Value(IAM_AD_GROUP_BASE)
    public String groupBase;
    @Value(IAM_AD_USER_BASE)
    private String userBase;
    @Value(IAM_AD_USER_BASE_PRIV)
    private String userBasePriv;
    @Value(IAM_AD_USER_BASE_SVC)
    private String userBaseSvc;
    @Value(IAM_AD_USER_SEARCH_FIELD)
    private String userSearchField;
    @Value(IAM_AD_GROUP_SEARCH_FIELD)
    private String groupSearchField;

    /**
     * Creates a {@link LdapTemplate} bound to the primary LDAP context source.
     *
     * @param contextSource the configured {@link LdapContextSource} for Active Directory
     * @return a ready-to-use {@link LdapTemplate}
     */
    @Bean (IAM_LDAP_TEMPLATE)
    LdapTemplate ldapTemplate(@Qualifier(IAM_LDAP_CONTEXT_SOURCE_ALT) LdapContextSource contextSource) {
        return new LdapTemplate(contextSource);
    }

    /**
     * Exposes the {@link LdapProperties} configuration bound to the {@code spring.ldap.*} prefix.
     *
     * @return a {@link LdapProperties} instance populated from application properties
     */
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
    LdapContextSource contextSourceTarget(@Qualifier(IAM_LDAP_PROPERTIES) LdapProperties ldapProperties, @Autowired Environment environment) {
        LdapContextSource source = new LdapContextSource();
        source.setUserDn(ldapProperties.getUsername());
        source.setPassword(ldapProperties.getPassword());
        source.setBase(ldapProperties.getBase());
        source.setUrls(determineUrls(ldapProperties, environment));
        source.setBaseEnvironmentProperties(Collections.unmodifiableMap(ldapProperties.getBaseEnvironment()));
        return source;
    }

    /**
     * Creates an {@link AuthenticationManager} for the base-user LDAP search base.
     *
     * @param contextSource            the primary LDAP context source
     * @param ldapAuthoritiesPopulator populator that resolves granted authorities from group membership
     * @return an {@link AuthenticationManager} bound to the base-user search base
     */
    @Bean(IAM_LDAP_AUTH_MANAGER)
    AuthenticationManager authenticationManager(@Qualifier(IAM_LDAP_CONTEXT_SOURCE_ALT) BaseLdapPathContextSource contextSource, LdapAuthoritiesPopulator ldapAuthoritiesPopulator) {
        LdapBindAuthenticationManagerFactory factory = new LdapBindAuthenticationManagerFactory(contextSource);
        factory.setUserSearchFilter("(" + userSearchField + "={0})");
        factory.setUserSearchBase(userBase);
        factory.setLdapAuthoritiesPopulator(ldapAuthoritiesPopulator);
        return factory.createAuthenticationManager();
    }

    /**
     * Creates an {@link AuthenticationManager} for the privileged-user LDAP search base.
     *
     * @param contextSource            the primary LDAP context source
     * @param ldapAuthoritiesPopulator populator that resolves granted authorities from group membership
     * @return an {@link AuthenticationManager} bound to the privileged-user search base
     */
    @Bean(IAM_LDAP_AUTH_MANAGER_PRIV)
    AuthenticationManager authenticationManagerPriv(@Qualifier(IAM_LDAP_CONTEXT_SOURCE_ALT) BaseLdapPathContextSource contextSource, LdapAuthoritiesPopulator ldapAuthoritiesPopulator) {
        LdapBindAuthenticationManagerFactory factory = new LdapBindAuthenticationManagerFactory(contextSource);
        factory.setUserSearchFilter("(" + userSearchField + "={0})");
        factory.setUserSearchBase(userBasePriv);
        factory.setLdapAuthoritiesPopulator(ldapAuthoritiesPopulator);
        return factory.createAuthenticationManager();
    }

    /**
     * Creates an {@link AuthenticationManager} for the service-account LDAP search base.
     *
     * @param contextSource            the primary LDAP context source
     * @param ldapAuthoritiesPopulator populator that resolves granted authorities from group membership
     * @return an {@link AuthenticationManager} bound to the service-account search base
     */
    @Bean(IAM_LDAP_AUTH_MANAGER_SVC)
    AuthenticationManager authenticationManagerSvc(@Qualifier(IAM_LDAP_CONTEXT_SOURCE_ALT) BaseLdapPathContextSource contextSource, LdapAuthoritiesPopulator ldapAuthoritiesPopulator) {
        LdapBindAuthenticationManagerFactory factory = new LdapBindAuthenticationManagerFactory(contextSource);
        factory.setUserSearchFilter("(" + userSearchField + "={0})");
        factory.setUserSearchBase(userBaseSvc);
        factory.setLdapAuthoritiesPopulator(ldapAuthoritiesPopulator);
        return factory.createAuthenticationManager();
    }

    /**
     * Creates a {@link LdapAuthoritiesPopulator} that uses {@link DefaultActiveDirectoryAuthoritiesPopulator}
     * when LDAP is an external directory (not the {@code standalone} or {@code in-memory} profiles).
     *
     * @return an Active Directory–aware authorities populator
     */
    @Bean
    @Profile(PROFILE_NOT_EMBEDDED)
    LdapAuthoritiesPopulator activeDirectoryAuthorities() {
        return new DefaultActiveDirectoryAuthoritiesPopulator();
    }

    /**
     * Creates a {@link LdapAuthoritiesPopulator} backed by {@link DefaultLdapAuthoritiesPopulator} for use
     * with the embedded LDAP directory of the {@code standalone} and {@code in-memory} profiles, which
     * has no Active Directory {@code memberOf} attribute: groups are found by searching for the user.
     *
     * @param contextSource the primary LDAP context source
     * @return a group-search–based authorities populator for the embedded directory
     */
    @Bean
    @Profile(PROFILE_EMBEDDED)
    LdapAuthoritiesPopulator authorities(@Qualifier(IAM_LDAP_CONTEXT_SOURCE_ALT) BaseLdapPathContextSource contextSource) {
        String groupSearchBase = this.groupBase;
        DefaultLdapAuthoritiesPopulator authorities =
                new DefaultLdapAuthoritiesPopulator(contextSource, groupSearchBase);
        authorities.setGroupSearchFilter("(" + groupSearchField + "={0})");
        authorities.setSearchSubtree(true);
        authorities.setRolePrefix("");
        return authorities;
    }

    /**
     * Creates a prototype-scoped read-only {@link DirContext} from the primary LDAP context source.
     * A new instance is returned per injection point to avoid shared connection state.
     *
     * @param contextSource the primary LDAP context source
     * @return a read-only {@link DirContext}
     */
    @Bean(IAM_LDAP_CONTEXT)
    @Scope(value = ConfigurableBeanFactory.SCOPE_PROTOTYPE)
    DirContext dirContext(@Qualifier(IAM_LDAP_CONTEXT_SOURCE_ALT) BaseLdapPathContextSource contextSource) {
        return contextSource.getReadOnlyContext();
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
}
