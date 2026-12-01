package org.chthonios.ldap.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * This class maps an LDAP Query result to a strong typed LDAP Group model.
 *
 * @since 1.0.0
 */

public class LdapGroupMapper {

    /**
     * Maps a list of raw LDAP query result maps to a list of {@link LdapGroup} instances.
     *
     * @param ldapResults the raw LDAP results, each entry being an attribute map
     * @return a list of mapped {@link LdapGroup} objects, or an empty list if the input is null
     */
    public static List<LdapGroup> mapToLdapGroupList(List<Map<String, List<String>>> ldapResults) {
        List<LdapGroup> groups = new ArrayList<>();

        if (ldapResults != null) {
            for (Map<String, List<String>> ldapResult : ldapResults) {
                groups.add(mapToLdapGroup(ldapResult));
            }
        }

        return groups;
    }

    /**
     * Streams a list of raw LDAP result maps to a list of {@link LdapGroup} instances.
     *
     * @param ldapData the raw LDAP results list
     * @return a list of mapped {@link LdapGroup} objects
     */
    public static List<LdapGroup> mapToLdapGroups(List<Map<String, List<String>>> ldapData) {
        return ldapData.stream()
                .map(LdapGroupMapper::mapToLdapGroup)
                .collect(Collectors.toList());
    }

    /**
     * Maps a single raw LDAP attribute map to a {@link LdapGroup} instance.
     *
     * @param ldapResult the raw LDAP attribute map for one directory entry
     * @return a populated {@link LdapGroup}, or {@code null} if the input map is null
     */
    public static LdapGroup mapToLdapGroup(Map<String, List<String>> ldapResult) {
        if (ldapResult == null) {
            return null;
        }

        LdapGroup group = new LdapGroup();

        // Use getSingleValue for most properties
        group.setDistinguishedName(getSingleValue(ldapResult, "distinguishedName"));
        group.setCn(getSingleValue(ldapResult, "cn"));
        group.setName(getSingleValue(ldapResult, "name"));
        group.setSAMAccountName(getSingleValue(ldapResult, "sAMAccountName"));
        group.setDescription(getSingleValue(ldapResult, "description"));
        group.setInfo(getSingleValue(ldapResult, "info"));
        group.setObjectGUID(getSingleValue(ldapResult, "objectGUID"));
        group.setObjectSid(getSingleValue(ldapResult, "objectSid"));
        group.setGroupType(getSingleValue(ldapResult, "groupType"));
        group.setWhenCreated(getSingleValue(ldapResult, "whenCreated"));
        group.setWhenChanged(getSingleValue(ldapResult, "whenChanged"));
        group.setUSNChanged(getSingleValue(ldapResult, "uSNChanged"));
        group.setInstanceType(getSingleValue(ldapResult, "instanceType"));
        group.setObjectClass(getSingleValue(ldapResult, "objectClass"));
        group.setSAMAccountType(getSingleValue(ldapResult, "sAMAccountType"));
        group.setDSCorePropagationData(getSingleValue(ldapResult, "dSCorePropagationData"));
        group.setUSNCreated(getSingleValue(ldapResult, "uSNCreated"));
        group.setObjectCategory(getSingleValue(ldapResult, "objectCategory"));
        group.setManagedBy(getSingleValue(ldapResult, "managedBy"));
        group.setMember(getListValue(ldapResult, "member"));
        group.setMemberOf(getListValue(ldapResult, "memberOf"));

        return group;
    }

    private static String getSingleValue(Map<String, List<String>> map, String key) {
        List<String> values = map.get(key);
        return (values != null && !values.isEmpty()) ? values.get(0) : "";
    }

    private static List<String> getListValue(Map<String, List<String>> map, String key) {
        return map.getOrDefault(key, List.of());
    }
}
