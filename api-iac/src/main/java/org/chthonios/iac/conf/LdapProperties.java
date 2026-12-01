package org.chthonios.iac.conf;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import static org.chthonios.core.conf.Properties.LDAP_PROPERTIES_PREFIX;

@Component
@ConfigurationProperties(prefix = LDAP_PROPERTIES_PREFIX)
/**
 * Spring Boot {@link org.springframework.boot.context.properties.ConfigurationProperties} binding
 * for LDAP query configuration.

 * <p>Binds properties prefixed with the LDAP properties prefix to configure user and group
 * query templates, organisational unit base DNs for standard users, privileged users, and
 * service accounts, and the group search base DN.</p>
 *
 * @since 1.0.0
 */
public class LdapProperties {

    private String userQueryTemplate = "(&(objectClass=user)(objectCategory=person)%s)";
    private String standardUserBase = "OU=Accounts,dc=dev,dc=chthonios,dc=org";
    private String privilegedUserBase = "OU=Accounts,OU=RBAC,dc=dev,dc=chthonios,dc=org";
    private String svcUserBase = "OU=Service Accounts,OU=RBAC,dc=dev,dc=chthonios,dc=org";
    private String groupQueryTemplate = "(&(objectClass=group)%s)";
    private String groupBase = "dc=dev,dc=chthonios,dc=org";

    // Getters and Setters
    public String getUserQueryTemplate() {
        return userQueryTemplate;
    }

    public void setUserQueryTemplate(String userQueryTemplate) {
        this.userQueryTemplate = userQueryTemplate;
    }

    public String getStandardUserBase() {
        return standardUserBase;
    }

    public void setStandardUserBase(String standardUserBase) {
        this.standardUserBase = standardUserBase;
    }

    public String getPrivilegedUserBase() {
        return privilegedUserBase;
    }

    public void setPrivilegedUserBase(String privilegedUserBase) {
        this.privilegedUserBase = privilegedUserBase;
    }

    public String getSvcUserBase() {
        return svcUserBase;
    }

    public void setSvcUserBase(String svcUserBase) {
        this.svcUserBase = svcUserBase;
    }

    public String getGroupQueryTemplate() {
        return groupQueryTemplate;
    }

    public void setGroupQueryTemplate(String groupQueryTemplate) {
        this.groupQueryTemplate = groupQueryTemplate;
    }

    public String getGroupBase() {
        return groupBase;
    }

    public void setGroupBase(String groupBase) {
        this.groupBase = groupBase;
    }
}
