package org.chthonios.ldap.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.io.Serializable;
import java.util.List;
/**
 * This class provides a strong typed LDAP User model.
 *
 * @since 1.0.0
 */

@JsonIgnoreProperties(ignoreUnknown = true)
public class LdapUser implements Serializable {
    private String lastLogoff;
    private String logonCount;
    private String mail;
    private String accountExpires;
    private String lastLogonTimestamp;
    private String employeeNumber;
    private String adminDisplayName;
    private String division;
    private String msExchRecipientTypeDetails;
    private String msExchRemoteRecipientType;
    private String msExchRecipientDisplayType;
    private String msExchVersion;
    private String userAccountControl;
    private String legacyExchangeDN;
    private String msExchSafeSendersHash;
    private String mailNickname;
    private String whenCreated;
    private String physicalDeliveryOfficeName;
    private String uSNChanged;
    private String sAMAccountName;
    private String givenName;
    private List<String> objectClass;
    @JsonProperty("msDS-KeyCredentialLink")
    private String msDSKeyCredentialLink;
    private String extensionAttribute9;
    private List<String> proxyAddresses;
    private String whenChanged;
    private String adminDescription;
    private String name;
    private String objectSid;
    private String objectCategory;
    private String pwdLastSet;
    private List<String> directReports;
    private String displayName;
    private String targetAddress;
    private String msExchBlockedSendersHash;
    private String description;
    private String distinguishedName;
    private String employeeID;
    private String title;
    private List<String> showInAddressBook;
    private String countryCode;
    private String objectGUID;
    private List<String> dSCorePropagationData;
    private String company;
    private List<String> memberOf;
    private String sn;
    private String uSNCreated;
    private String department;
    private String codePage;
    private String extensionAttribute10;
    private String userPrincipalName;
    private String lastLogon;
    private String st;
    private String badPasswordTime;
    private String c;
    private String manager;
    private String instanceType;
    private String mobile;
    private String msExchArchiveStatus;
    @JsonProperty("msDS-ExternalDirectoryObjectId")
    private String msDSExternalDirectoryObjectId;
    private String streetAddress;
    private String primaryGroupID;
    private String sAMAccountType;
    private List<String> msExchUMDtmfMap;
    private List<String> msExchPoliciesExcluded;
    private String badPwdCount;

    public String getLastLogoff() {
        return lastLogoff;
    }

    public void setLastLogoff(String lastLogoff) {
        this.lastLogoff = lastLogoff;
    }

    public String getLogonCount() {
        return logonCount;
    }

    public void setLogonCount(String logonCount) {
        this.logonCount = logonCount;
    }

    public String getMail() {
        return mail;
    }

    public void setMail(String mail) {
        this.mail = mail;
    }

    public String getAccountExpires() {
        return accountExpires;
    }

    public void setAccountExpires(String accountExpires) {
        this.accountExpires = accountExpires;
    }

    public String getLastLogonTimestamp() {
        return lastLogonTimestamp;
    }

    public void setLastLogonTimestamp(String lastLogonTimestamp) {
        this.lastLogonTimestamp = lastLogonTimestamp;
    }

    public String getEmployeeNumber() {
        return employeeNumber;
    }

    public void setEmployeeNumber(String employeeNumber) {
        this.employeeNumber = employeeNumber;
    }

    public String getAdminDisplayName() {
        return adminDisplayName;
    }

    public void setAdminDisplayName(String adminDisplayName) {
        this.adminDisplayName = adminDisplayName;
    }

    public String getDivision() {
        return division;
    }

    public void setDivision(String division) {
        this.division = division;
    }

    public String getMsExchRecipientTypeDetails() {
        return msExchRecipientTypeDetails;
    }

    public void setMsExchRecipientTypeDetails(String msExchRecipientTypeDetails) {
        this.msExchRecipientTypeDetails = msExchRecipientTypeDetails;
    }

    public String getMsExchRemoteRecipientType() {
        return msExchRemoteRecipientType;
    }

    public void setMsExchRemoteRecipientType(String msExchRemoteRecipientType) {
        this.msExchRemoteRecipientType = msExchRemoteRecipientType;
    }

    public String getMsExchRecipientDisplayType() {
        return msExchRecipientDisplayType;
    }

    public void setMsExchRecipientDisplayType(String msExchRecipientDisplayType) {
        this.msExchRecipientDisplayType = msExchRecipientDisplayType;
    }

    public String getMsExchVersion() {
        return msExchVersion;
    }

    public void setMsExchVersion(String msExchVersion) {
        this.msExchVersion = msExchVersion;
    }

    public String getUserAccountControl() {
        return userAccountControl;
    }

    public void setUserAccountControl(String userAccountControl) {
        this.userAccountControl = userAccountControl;
    }

    public String getLegacyExchangeDN() {
        return legacyExchangeDN;
    }

    public void setLegacyExchangeDN(String legacyExchangeDN) {
        this.legacyExchangeDN = legacyExchangeDN;
    }

    public String getMsExchSafeSendersHash() {
        return msExchSafeSendersHash;
    }

    public void setMsExchSafeSendersHash(String msExchSafeSendersHash) {
        this.msExchSafeSendersHash = msExchSafeSendersHash;
    }

    public String getMailNickname() {
        return mailNickname;
    }

    public void setMailNickname(String mailNickname) {
        this.mailNickname = mailNickname;
    }

    public String getWhenCreated() {
        return whenCreated;
    }

    public void setWhenCreated(String whenCreated) {
        this.whenCreated = whenCreated;
    }

    public String getPhysicalDeliveryOfficeName() {
        return physicalDeliveryOfficeName;
    }

    public void setPhysicalDeliveryOfficeName(String physicalDeliveryOfficeName) {
        this.physicalDeliveryOfficeName = physicalDeliveryOfficeName;
    }

    public String getUSNChanged() {
        return uSNChanged;
    }

    public void setUSNChanged(String uSNChanged) {
        this.uSNChanged = uSNChanged;
    }

    public String getSAMAccountName() {
        return sAMAccountName;
    }

    public void setSAMAccountName(String sAMAccountName) {
        this.sAMAccountName = sAMAccountName;
    }

    public String getGivenName() {
        return givenName;
    }

    public void setGivenName(String givenName) {
        this.givenName = givenName;
    }

    public List<String> getObjectClass() {
        return objectClass;
    }

    public void setObjectClass(List<String> objectClass) {
        this.objectClass = objectClass;
    }

    public String getMsDSKeyCredentialLink() {
        return msDSKeyCredentialLink;
    }

    public void setMsDSKeyCredentialLink(String msDSKeyCredentialLink) {
        this.msDSKeyCredentialLink = msDSKeyCredentialLink;
    }

    public String getExtensionAttribute9() {
        return extensionAttribute9;
    }

    public void setExtensionAttribute9(String extensionAttribute9) {
        this.extensionAttribute9 = extensionAttribute9;
    }

    public List<String> getProxyAddresses() {
        return proxyAddresses;
    }

    public void setProxyAddresses(List<String> proxyAddresses) {
        this.proxyAddresses = proxyAddresses;
    }

    public String getWhenChanged() {
        return whenChanged;
    }

    public void setWhenChanged(String whenChanged) {
        this.whenChanged = whenChanged;
    }

    public String getAdminDescription() {
        return adminDescription;
    }

    public void setAdminDescription(String adminDescription) {
        this.adminDescription = adminDescription;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getObjectSid() {
        return objectSid;
    }

    public void setObjectSid(String objectSid) {
        this.objectSid = objectSid;
    }

    public String getObjectCategory() {
        return objectCategory;
    }

    public void setObjectCategory(String objectCategory) {
        this.objectCategory = objectCategory;
    }

    public String getPwdLastSet() {
        return pwdLastSet;
    }

    public void setPwdLastSet(String pwdLastSet) {
        this.pwdLastSet = pwdLastSet;
    }

    public List<String> getDirectReports() {
        return directReports;
    }

    public void setDirectReports(List<String> directReports) {
        this.directReports = directReports;
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public String getTargetAddress() {
        return targetAddress;
    }

    public void setTargetAddress(String targetAddress) {
        this.targetAddress = targetAddress;
    }

    public String getMsExchBlockedSendersHash() {
        return msExchBlockedSendersHash;
    }

    public void setMsExchBlockedSendersHash(String msExchBlockedSendersHash) {
        this.msExchBlockedSendersHash = msExchBlockedSendersHash;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getDistinguishedName() {
        return distinguishedName;
    }

    public void setDistinguishedName(String distinguishedName) {
        this.distinguishedName = distinguishedName;
    }

    public String getEmployeeID() {
        return employeeID;
    }

    public void setEmployeeID(String employeeID) {
        this.employeeID = employeeID;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public List<String> getShowInAddressBook() {
        return showInAddressBook;
    }

    public void setShowInAddressBook(List<String> showInAddressBook) {
        this.showInAddressBook = showInAddressBook;
    }

    public String getCountryCode() {
        return countryCode;
    }

    public void setCountryCode(String countryCode) {
        this.countryCode = countryCode;
    }

    public String getObjectGUID() {
        return objectGUID;
    }

    public void setObjectGUID(String objectGUID) {
        this.objectGUID = objectGUID;
    }

    public List<String> getDSCorePropagationData() {
        return dSCorePropagationData;
    }

    public void setDSCorePropagationData(List<String> dSCorePropagationData) {
        this.dSCorePropagationData = dSCorePropagationData;
    }

    public String getCompany() {
        return company;
    }

    public void setCompany(String company) {
        this.company = company;
    }

    public List<String> getMemberOf() {
        return memberOf;
    }

    public void setMemberOf(List<String> memberOf) {
        this.memberOf = memberOf;
    }

    public String getSn() {
        return sn;
    }

    public void setSn(String sn) {
        this.sn = sn;
    }

    public String getUSNCreated() {
        return uSNCreated;
    }

    public void setUSNCreated(String uSNCreated) {
        this.uSNCreated = uSNCreated;
    }

    public String getDepartment() {
        return department;
    }

    public void setDepartment(String department) {
        this.department = department;
    }

    public String getCodePage() {
        return codePage;
    }

    public void setCodePage(String codePage) {
        this.codePage = codePage;
    }

    public String getExtensionAttribute10() {
        return extensionAttribute10;
    }

    public void setExtensionAttribute10(String extensionAttribute10) {
        this.extensionAttribute10 = extensionAttribute10;
    }

    public String getUserPrincipalName() {
        return userPrincipalName;
    }

    public void setUserPrincipalName(String userPrincipalName) {
        this.userPrincipalName = userPrincipalName;
    }

    public String getLastLogon() {
        return lastLogon;
    }

    public void setLastLogon(String lastLogon) {
        this.lastLogon = lastLogon;
    }

    public String getSt() {
        return st;
    }

    public void setSt(String st) {
        this.st = st;
    }

    public String getBadPasswordTime() {
        return badPasswordTime;
    }

    public void setBadPasswordTime(String badPasswordTime) {
        this.badPasswordTime = badPasswordTime;
    }

    public String getC() {
        return c;
    }

    public void setC(String c) {
        this.c = c;
    }

    public String getManager() {
        return manager;
    }

    public void setManager(String manager) {
        this.manager = manager;
    }

    public String getInstanceType() {
        return instanceType;
    }

    public void setInstanceType(String instanceType) {
        this.instanceType = instanceType;
    }

    public String getMobile() {
        return mobile;
    }

    public void setMobile(String mobile) {
        this.mobile = mobile;
    }

    public String getMsExchArchiveStatus() {
        return msExchArchiveStatus;
    }

    public void setMsExchArchiveStatus(String msExchArchiveStatus) {
        this.msExchArchiveStatus = msExchArchiveStatus;
    }

    public String getMsDSExternalDirectoryObjectId() {
        return msDSExternalDirectoryObjectId;
    }

    public void setMsDSExternalDirectoryObjectId(String msDSExternalDirectoryObjectId) {
        this.msDSExternalDirectoryObjectId = msDSExternalDirectoryObjectId;
    }

    public String getStreetAddress() {
        return streetAddress;
    }

    public void setStreetAddress(String streetAddress) {
        this.streetAddress = streetAddress;
    }

    public String getPrimaryGroupID() {
        return primaryGroupID;
    }

    public void setPrimaryGroupID(String primaryGroupID) {
        this.primaryGroupID = primaryGroupID;
    }

    public String getSAMAccountType() {
        return sAMAccountType;
    }

    public void setSAMAccountType(String sAMAccountType) {
        this.sAMAccountType = sAMAccountType;
    }

    public List<String> getMsExchUMDtmfMap() {
        return msExchUMDtmfMap;
    }

    public void setMsExchUMDtmfMap(List<String> msExchUMDtmfMap) {
        this.msExchUMDtmfMap = msExchUMDtmfMap;
    }

    public List<String> getMsExchPoliciesExcluded() {
        return msExchPoliciesExcluded;
    }

    public void setMsExchPoliciesExcluded(List<String> msExchPoliciesExcluded) {
        this.msExchPoliciesExcluded = msExchPoliciesExcluded;
    }

    public String getBadPwdCount() {
        return badPwdCount;
    }

    public void setBadPwdCount(String badPwdCount) {
        this.badPwdCount = badPwdCount;
    }
}
