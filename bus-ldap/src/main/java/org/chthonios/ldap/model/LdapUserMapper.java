package org.chthonios.ldap.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * This class maps an LDAP Query result to a strong typed LDAP User model.
 *
 * @since 1.0.0
 */

public class LdapUserMapper {

    /**
     * Streams a list of raw LDAP result maps to a list of {@link LdapUser} instances.
     *
     * @param ldapData the raw LDAP results list
     * @return a list of mapped {@link LdapUser} objects
     */
    public static List<LdapUser> mapToLdapUser(List<Map<String, List<String>>> ldapData) {
        return ldapData.stream()
                .map(LdapUserMapper::mapToLdapUser)
                .collect(Collectors.toList());
    }
    /**
     * Maps a list of raw LDAP result maps to a list of {@link LdapUser} instances using an
     * iterative (non-streaming) approach.
     *
     * @param ldapData the raw LDAP results list
     * @return a list of mapped {@link LdapUser} objects
     */
    public static List<LdapUser> mapToLdapUserList(List<Map<String, List<String>>> ldapData) {
        List<LdapUser> list = new ArrayList<>();
        for (Map<String, List<String>> map : ldapData) {
            list.add(mapToLdapUser(map));
        }
        return list;
    }

    private static LdapUser mapToLdapUser(Map<String, List<String>> userMap) {
        LdapUser ldapUser = new LdapUser();
        ldapUser.setLastLogoff(getSingleValue(userMap, "lastLogoff"));
        ldapUser.setLogonCount(getSingleValue(userMap, "logonCount"));
        ldapUser.setMail(getSingleValue(userMap, "mail"));
        ldapUser.setAccountExpires(getSingleValue(userMap, "accountExpires"));
        ldapUser.setLastLogonTimestamp(getSingleValue(userMap, "lastLogonTimestamp"));
        ldapUser.setEmployeeNumber(getSingleValue(userMap, "employeeNumber"));
        ldapUser.setAdminDisplayName(getSingleValue(userMap, "adminDisplayName"));
        ldapUser.setDivision(getSingleValue(userMap, "division"));
        ldapUser.setMsExchRecipientTypeDetails(getSingleValue(userMap, "msExchRecipientTypeDetails"));
        ldapUser.setMsExchRemoteRecipientType(getSingleValue(userMap, "msExchRemoteRecipientType"));
        ldapUser.setMsExchRecipientDisplayType(getSingleValue(userMap, "msExchRecipientDisplayType"));
        ldapUser.setMsExchVersion(getSingleValue(userMap, "msExchVersion"));
        ldapUser.setUserAccountControl(getSingleValue(userMap, "userAccountControl"));
        ldapUser.setLegacyExchangeDN(getSingleValue(userMap, "legacyExchangeDN"));
        ldapUser.setMsExchSafeSendersHash(getSingleValue(userMap, "msExchSafeSendersHash"));
        ldapUser.setMailNickname(getSingleValue(userMap, "mailNickname"));
        ldapUser.setWhenCreated(getSingleValue(userMap, "whenCreated"));
        ldapUser.setPhysicalDeliveryOfficeName(getSingleValue(userMap, "physicalDeliveryOfficeName"));
        ldapUser.setSAMAccountName(getSingleValue(userMap, "sAMAccountName"));
        ldapUser.setGivenName(getSingleValue(userMap, "givenName"));
        ldapUser.setObjectClass(getListValue(userMap, "objectClass"));
        ldapUser.setMsDSKeyCredentialLink(getSingleValue(userMap, "msDS-ExternalDirectoryObjectId"));
        ldapUser.setMsDSKeyCredentialLink(getSingleValue(userMap, "msDSKeyCredentialLink"));
        ldapUser.setExtensionAttribute9(getSingleValue(userMap, "extensionAttribute9"));
        ldapUser.setProxyAddresses(getListValue(userMap, "proxyAddresses"));
        ldapUser.setWhenChanged(getSingleValue(userMap, "whenChanged"));
        ldapUser.setAdminDescription(getSingleValue(userMap, "adminDescription"));
        ldapUser.setName(getSingleValue(userMap, "name"));
        ldapUser.setObjectSid(getSingleValue(userMap, "objectSid"));
        ldapUser.setObjectCategory(getSingleValue(userMap, "objectCategory"));
        ldapUser.setPwdLastSet(getSingleValue(userMap, "pwdLastSet"));
        ldapUser.setDirectReports(getListValue(userMap, "directReports"));
        ldapUser.setDisplayName(getSingleValue(userMap, "displayName"));
        ldapUser.setTargetAddress(getSingleValue(userMap, "targetAddress"));
        ldapUser.setMsExchBlockedSendersHash(getSingleValue(userMap, "msExchBlockedSendersHash"));
        ldapUser.setDescription(getSingleValue(userMap, "description"));
        ldapUser.setDistinguishedName(getSingleValue(userMap, "distinguishedName"));
        ldapUser.setEmployeeID(getSingleValue(userMap, "employeeID"));
        ldapUser.setTitle(getSingleValue(userMap, "title"));
        ldapUser.setShowInAddressBook(getListValue(userMap, "showInAddressBook"));
        ldapUser.setCountryCode(getSingleValue(userMap, "countryCode"));
        ldapUser.setObjectGUID(getSingleValue(userMap, "objectGUID"));
        ldapUser.setDSCorePropagationData(getListValue(userMap, "dSCorePropagationData"));
        ldapUser.setCompany(getSingleValue(userMap, "company"));
        ldapUser.setMemberOf(getListValue(userMap, "memberOf"));
        ldapUser.setSn(getSingleValue(userMap, "sn"));
        ldapUser.setUSNCreated(getSingleValue(userMap, "uSNCreated"));
        ldapUser.setDepartment(getSingleValue(userMap, "department"));
        ldapUser.setCodePage(getSingleValue(userMap, "codePage"));
        ldapUser.setExtensionAttribute10(getSingleValue(userMap, "extensionAttribute10"));
        ldapUser.setLastLogon(getSingleValue(userMap, "lastLogon"));
        ldapUser.setSt(getSingleValue(userMap, "st"));
        ldapUser.setBadPasswordTime(getSingleValue(userMap, "badPasswordTime"));
        ldapUser.setC(getSingleValue(userMap, "c"));
        ldapUser.setManager(getSingleValue(userMap, "manager"));
        ldapUser.setInstanceType(getSingleValue(userMap, "instanceType"));
        ldapUser.setMobile(getSingleValue(userMap, "mobile"));
        ldapUser.setMsExchArchiveStatus(getSingleValue(userMap, "msExchArchiveStatus"));
        ldapUser.setMsDSExternalDirectoryObjectId(getSingleValue(userMap, "msDSExternalDirectoryObjectId"));
        ldapUser.setStreetAddress(getSingleValue(userMap, "streetAddress"));
        ldapUser.setPrimaryGroupID(getSingleValue(userMap, "primaryGroupID"));
        ldapUser.setSAMAccountType(getSingleValue(userMap, "sAMAccountType"));
        ldapUser.setMsExchUMDtmfMap(getListValue(userMap, "msExchUMDtmfMap"));
        ldapUser.setMsExchPoliciesExcluded(getListValue(userMap, "msExchPoliciesExcluded"));
        ldapUser.setBadPwdCount(getSingleValue(userMap, "badPwdCount"));
        return ldapUser;
    }

    private static String getSingleValue(Map<String, List<String>> map, String key) {
        List<String> values = map.get(key);
        return (values != null && !values.isEmpty()) ? values.get(0) : "";
    }

    private static List<String> getListValue(Map<String, List<String>> map, String key) {
        return map.getOrDefault(key, List.of());
    }
}
