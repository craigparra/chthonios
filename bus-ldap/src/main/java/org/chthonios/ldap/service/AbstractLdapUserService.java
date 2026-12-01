package org.chthonios.ldap.service;

import org.chthonios.ldap.sdk.Ldap;
import org.chthonios.ldap.model.LdapGroup;
import org.chthonios.ldap.model.LdapUser;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import static org.chthonios.core.conf.Properties.*;

/**
 * Provides common abstract methods for LDAP based services via the SDK client
 *
 * @since 1.0.0
 */
@Component
public class AbstractLdapUserService {

    @Autowired
    protected Ldap ldap = null;

    @Value(LDAP_USER_QUERY_TEMPLATE)
    protected String ldapUserQueryTemplate;

    @Value(LDAP_USER_BASE_STANDARD)
    protected String standardLdapUserBase;

    @Value(LDAP_USER_BASE_PRIVILEGED)
    protected String privilegedLdapUserBase;

    @Value(LDAP_USER_BASE_SERVICE)
    protected String svcLdapUserBase;

    @Value(LDAP_GROUP_QUERY_TEMPLATE)
    protected String ldapGroupQueryTemplate;

    @Value(LDAP_GROUP_BASE)
    protected String ldapGroupBase;

    /**
     * Retrieves an LDAP group by its sAMAccountName.
     *
     * @param groupsAMAccountName the sAMAccountName of the group to look up
     * @return the matching {@link LdapGroup}, or {@code null} if not found
     * @throws Exception if the LDAP query fails
     */
    public LdapGroup getLdapGroup(String groupsAMAccountName) throws Exception {
        String query = String.format(ldapGroupQueryTemplate, "(sAMAccountName=" + groupsAMAccountName + ")");
        return ldap.getLdapGroup(query, ldapGroupBase).getBody();
    }

    /**
     * Retrieves an LDAP user by email address or sAMAccountName handle.
     * Automatically selects the correct LDAP base (standard, privileged, or service account)
     * based on the handle prefix.
     *
     * @param handle the user's email address or sAMAccountName
     * @return the matching {@link LdapUser}, or {@code null} if not found
     * @throws Exception if the LDAP query fails
     */
    public LdapUser getLdapUser(String handle) throws Exception {
        String query = "";
        String base = standardLdapUserBase;

        if (handle.contains("@")) {
            query = String.format(ldapUserQueryTemplate, "(mail="+escapeSearchQuery(handle)+")");
        } else {
            query = String.format(ldapUserQueryTemplate, "(sAMAccountName="+escapeSearchQuery(handle)+")");
            if (handle.startsWith("pa_")) base = privilegedLdapUserBase;
            if (handle.startsWith("svc")) base = svcLdapUserBase;
        }
        return ldap.getLdapUser(query,base).getBody();
    }

    /**
     * Escapes special characters in an LDAP search filter value to prevent injection.
     *
     * @param query the raw search filter value
     * @return the escaped filter value safe for use in an LDAP query
     */
    protected String escapeSearchQuery(String query){
        return query.replace("*","")
                .replace(")","\\)")
                .replace("(","\\)");
    }

    /**
     * Escapes special characters in an LDAP distinguished name to prevent injection.
     *
     * @param dn the raw distinguished name string
     * @return the escaped DN safe for use in LDAP operations
     */
    protected String escapeLdapDN(String dn) {
        return dn.replace("\\", "\\\\").replace(",", "\\,");
    }
}
