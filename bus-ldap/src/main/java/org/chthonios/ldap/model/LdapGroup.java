package org.chthonios.ldap.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import org.chthonios.core.bus.AbstractHttpProcessor;
import org.chthonios.core.sdk.AbstractHttpClient;
import java.util.List;
import java.util.Map;

/**
 * This class provides a strong typed LDAP Group model.
 *
 * @since 1.0.0
 */

public class LdapGroup {
    private String distinguishedName;
    private String cn;
    private String name;
    private String sAMAccountName;
    private String description;
    private String info;
    private List<String> member;
    private List<String> memberOf;
    private String objectGUID;
    private String objectSid;
    private String groupType;
    private String whenCreated;
    private String whenChanged;
    private String uSNChanged;
    private String instanceType;
    private String objectClass;
    private String sAMAccountType;
    private String dSCorePropagationData;
    private String uSNCreated;
    private String objectCategory;
    private String managedBy;

    @JsonIgnore
    private Map<String, String> attributes;

    public LdapGroup() {
    }

    public LdapGroup(String distinguishedName, String cn, String name, String sAMAccountName, String description, String info, List<String> member, List<String> memberOf, String objectGUID, String objectSid, String groupType, String whenCreated, String whenChanged, String uSNChanged, String instanceType, String objectClass, String sAMAccountType, String dSCorePropagationData, String uSNCreated, String objectCategory, String managedBy, Map<String, String> attributes) {
        this.distinguishedName = distinguishedName;
        this.cn = cn;
        this.name = name;
        this.sAMAccountName = sAMAccountName;
        this.description = description;
        this.info = info;
        this.member = member;
        this.memberOf = memberOf;
        this.objectGUID = objectGUID;
        this.objectSid = objectSid;
        this.groupType = groupType;
        this.whenCreated = whenCreated;
        this.whenChanged = whenChanged;
        this.uSNChanged = uSNChanged;
        this.instanceType = instanceType;
        this.objectClass = objectClass;
        this.sAMAccountType = sAMAccountType;
        this.dSCorePropagationData = dSCorePropagationData;
        this.uSNCreated = uSNCreated;
        this.objectCategory = objectCategory;
        this.managedBy = managedBy;
        this.attributes = attributes;
    }

    public String getDistinguishedName() {
        return distinguishedName;
    }

    public void setDistinguishedName(String distinguishedName) {
        this.distinguishedName = distinguishedName;
    }

    public String getCn() {
        return cn;
    }

    public void setCn(String cn) {
        this.cn = cn;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getSAMAccountName() {
        return sAMAccountName;
    }

    public void setSAMAccountName(String sAMAccountName) {
        this.sAMAccountName = sAMAccountName;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getInfo() {
        return info;
    }

    public void setInfo(String info) {
        this.info = info;
    }

    public List<String> getMember() {
        return member;
    }

    public void setMember(List<String> member) {
        this.member = member;
    }

    public List<String> getMemberOf() {
        return memberOf;
    }

    public void setMemberOf(List<String> memberOf) {
        this.memberOf = memberOf;
    }

    public String getObjectGUID() {
        return objectGUID;
    }

    public void setObjectGUID(String objectGUID) {
        this.objectGUID = objectGUID;
    }

    public String getObjectSid() {
        return objectSid;
    }

    public void setObjectSid(String objectSid) {
        this.objectSid = objectSid;
    }

    public String getGroupType() {
        return groupType;
    }

    public void setGroupType(String groupType) {
        this.groupType = groupType;
    }

    public String getWhenCreated() {
        return whenCreated;
    }

    public void setWhenCreated(String whenCreated) {
        this.whenCreated = whenCreated;
    }

    public String getWhenChanged() {
        return whenChanged;
    }

    public void setWhenChanged(String whenChanged) {
        this.whenChanged = whenChanged;
    }

    public String getUSNChanged() {
        return uSNChanged;
    }

    public void setUSNChanged(String uSNChanged) {
        this.uSNChanged = uSNChanged;
    }

    public String getInstanceType() {
        return instanceType;
    }

    public void setInstanceType(String instanceType) {
        this.instanceType = instanceType;
    }

    public String getObjectClass() {
        return objectClass;
    }

    public void setObjectClass(String objectClass) {
        this.objectClass = objectClass;
    }

    public String getSAMAccountType() {
        return sAMAccountType;
    }

    public void setSAMAccountType(String sAMAccountType) {
        this.sAMAccountType = sAMAccountType;
    }

    public String getDSCorePropagationData() {
        return dSCorePropagationData;
    }

    public void setDSCorePropagationData(String dSCorePropagationData) {
        this.dSCorePropagationData = dSCorePropagationData;
    }

    public String getUSNCreated() {
        return uSNCreated;
    }

    public void setUSNCreated(String uSNCreated) {
        this.uSNCreated = uSNCreated;
    }

    public String getObjectCategory() {
        return objectCategory;
    }

    public void setObjectCategory(String objectCategory) {
        this.objectCategory = objectCategory;
    }

    public String getManagedBy() {
        return managedBy;
    }

    public void setManagedBy(String managedBy) {
        this.managedBy = managedBy;
    }

    public Map<String, String> getAttributes() {
        return attributes;
    }

    public void setAttributes(Map<String, String> attributes) {
        this.attributes = attributes;
    }
}
