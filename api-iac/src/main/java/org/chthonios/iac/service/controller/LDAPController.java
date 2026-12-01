package org.chthonios.iac.service.controller;

import org.chthonios.ldap.sdk.Ldap;
import org.chthonios.ldap.model.LdapGroup;
import org.chthonios.ldap.model.LdapUser;
import org.chthonios.core.lang.ResourceNotFoundException;
import org.chthonios.iac.conf.LdapProperties;
import org.chthonios.iac.model.core.GlobalMetadata;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.rbac.GroupSpec;
import org.chthonios.iac.model.rbac.UserSpec;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Controller that proxies resource operations to an LDAP directory via the
 * {@link Ldap} SDK client.
 *
 * <p>Handles {@code user} and {@code group} resource kinds by delegating get, list,
 * create, update, and delete operations to the configured LDAP server.</p>
 *
 * @since 1.0.0
 */
public class LDAPController extends DefaultController {

    protected Ldap ldap;
    private String ldapUserQueryTemplate = "";
    private String standardLdapUserBase = "";
    private String privilegedLdapUserBase = "";
    private String svcLdapUserBase = "";
    private String ldapGroupQueryTemplate = "";
    private String ldapGroupBase = "";

    private static final Pattern CN_PATTERN = Pattern.compile("CN=([^,]+)", Pattern.CASE_INSENSITIVE);


    public LDAPController() {

    }

    public LDAPController(String apiVersion, String kind, Ldap ldap, LdapProperties ldapProperties) {
        super(apiVersion, kind);
        this.ldap = ldap;
        this.ldapUserQueryTemplate = ldapProperties.getUserQueryTemplate();
        this.standardLdapUserBase = ldapProperties.getStandardUserBase();
        this.privilegedLdapUserBase = ldapProperties.getPrivilegedUserBase();
        this.svcLdapUserBase = ldapProperties.getSvcUserBase();
        this.ldapGroupQueryTemplate = ldapProperties.getGroupQueryTemplate();
        this.ldapGroupBase = ldapProperties.getGroupBase();
    }


    public Resource getResource(String namespace, String name) throws Exception {
        return switch (this.getKind()) {
            case "user" ->
                    Optional.ofNullable(getLdapUser(name)).map(this::mapToResource).orElseThrow(() -> new ResourceNotFoundException("User not found: " + name));
            case "group" -> Optional.ofNullable(getLdapGroup(name)).map(ldapGroup -> {
                try {
                    return mapToResource(ldapGroup);
                } catch (Exception e) {
                    throw new RuntimeException("Group member info not found: " + name);
                }
            }).orElseThrow(() -> new ResourceNotFoundException("Group not found: " + name));
            default -> null;
        };
    }

    public Resource listResource(Resource resource) throws Exception {
        return resource;
    }

    private Resource mapToResource(LdapUser ldapUser) {
        Resource resource = new Resource();
        resource.setApiVersion("rbac.chthonios.org/v1");
        resource.setKind("User");

        GlobalMetadata metadata = new GlobalMetadata();
        metadata.setName(ldapUser.getSAMAccountName());
        resource.setMetadata(metadata);

        String displayName = ldapUser.getDisplayName();
        String email = ldapUser.getMail();
        String title = ldapUser.getTitle();
        String department = ldapUser.getDepartment();
        String division = ldapUser.getDivision();
        String company = ldapUser.getCompany();
        String location = ldapUser.getStreetAddress() + " (" + ldapUser.getSt() + ")";
        List<String> groups = Optional.ofNullable(ldapUser.getMemberOf()).orElse(Collections.emptyList()).stream()
                .map(this::extractCN)
                .filter(cn -> cn != null && !cn.isEmpty())
                .collect(Collectors.toList());

        UserSpec spec = new UserSpec(displayName, email, title, department, division, company, location, groups);
        resource.setSpec(spec);

        return resource;
    }

    private String extractCN(String dn) {
        if (dn == null || dn.isEmpty()) {
            return dn;
        }

        Matcher matcher = CN_PATTERN.matcher(dn);
        return matcher.find() ? matcher.group(1) : dn;
    }

    private Resource mapToResource(LdapGroup ldapGroup) throws Exception {
        Resource resource = new Resource();
        resource.setApiVersion("rbac.chthonios.org/v1");
        resource.setKind("Group");

        GlobalMetadata metadata = new GlobalMetadata();
        metadata.setName(ldapGroup.getSAMAccountName());
        resource.setMetadata(metadata);

        GroupSpec spec = new GroupSpec(getLdapUsersFromDNList(ldapGroup.getMember()));
        resource.setSpec(spec);

        return resource;
    }

    private List<String> getLdapUsersFromDNList(List<String> distinguishedNames) throws Exception {
        if (distinguishedNames == null || distinguishedNames.isEmpty()) {
            return Collections.emptyList();
        }

        Map<String, List<String>> dnsByBase = distinguishedNames.stream()
                .collect(Collectors.groupingBy(this::getBaseDNForDistinguishedName));

        return dnsByBase.entrySet().stream()
                .flatMap(entry -> queryLdapUsers(entry.getValue(), entry.getKey()).stream())
                .sorted()
                .distinct()
                .collect(Collectors.toList());
    }

    private String getBaseDNForDistinguishedName(String dn) {
        if (dn.contains("OU=Service Accounts")) {
            return svcLdapUserBase;
        } else if (dn.contains("OU=Privileged")) {
            return privilegedLdapUserBase;
        } else {
            return standardLdapUserBase;
        }
    }

    private List<String> queryLdapUsers(List<String> dns, String baseDN) {
        try {
            String query = buildDistinguishedNameQuery(dns);
            List<LdapUser> ldapUsers = ldap.getLdapUsers(query, baseDN).getBody();
            return ldapUsers.stream().map(LdapUser::getSAMAccountName).collect(Collectors.toList());
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    private String buildDistinguishedNameQuery(List<String> distinguishedNames) {
        return distinguishedNames.stream()
                .map(dn -> "(distinguishedName=" + escapeLdapDN(dn) + ")")
                .collect(Collectors.joining("", "(|", ")"));
    }

    protected LdapGroup getLdapGroup(String groupsAMAccountName) throws Exception {
        String query = String.format(this.ldapGroupQueryTemplate, "(sAMAccountName=" + groupsAMAccountName + ")");
        return (LdapGroup) this.ldap.getLdapGroup(query, this.ldapGroupBase).getBody();
    }

    protected LdapUser getLdapUser(String handle) throws Exception {
        String query = "";
        String base = standardLdapUserBase;
        String var10000;
        Object[] var10001;
        String var10004;
        if (handle.contains("@")) {
            var10000 = ldapUserQueryTemplate;
            var10001 = new Object[1];
            var10004 = escapeSearchQuery(handle);
            var10001[0] = "(mail=" + var10004 + ")";
            query = String.format(var10000, var10001);
        } else {
            var10000 = ldapUserQueryTemplate;
            var10001 = new Object[1];
            var10004 = escapeSearchQuery(handle);
            var10001[0] = "(sAMAccountName=" + var10004 + ")";
            query = String.format(var10000, var10001);
            if (handle.startsWith("pa_")) {
                base = privilegedLdapUserBase;
            }

            if (handle.startsWith("svc")) {
                base = svcLdapUserBase;
            }
        }

        return (LdapUser) this.ldap.getLdapUser(query, base).getBody();
    }

    protected String escapeSearchQuery(String query) {
        return query.replace("*", "").replace(")", "\\)").replace("(", "\\)");
    }

    protected String escapeLdapDN(String dn) {
        return dn.replace("\\", "\\\\").replace(",", "\\,");
    }

}
