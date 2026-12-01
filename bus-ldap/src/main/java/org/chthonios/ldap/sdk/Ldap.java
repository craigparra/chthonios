package org.chthonios.ldap.sdk;

import org.chthonios.ldap.bus.LdapRoutes;
import tools.jackson.core.type.TypeReference;
import org.chthonios.ldap.model.LdapGroup;
import org.chthonios.ldap.model.LdapUser;
import org.chthonios.core.sdk.AbstractClient;
import org.chthonios.core.model.RemoteExchange;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.LDAP_QUEUE_URI_SDK;
import static org.chthonios.ldap.model.LdapUserMapper.mapToLdapUserList;
import static org.chthonios.ldap.model.LdapGroupMapper.mapToLdapGroupList;

/**
 * Client side SDK class for the {@link LdapRoutes}.
 *
 * @since 1.0.0
 */
@Component
public class Ldap extends AbstractClient {


    @Value(LDAP_QUEUE_URI_SDK)
    private String uri;

    Logger logger = LoggerFactory.getLogger(Ldap.class);

    /**
     * Queries LDAP for users matching the given filter using default base, scope, and page size.
     *
     * @param query the LDAP filter string
     * @return a {@link org.chthonios.core.model.RemoteExchange} containing the list of {@link LdapUser} results
     * @throws Exception if the remote LDAP call fails
     */
    public RemoteExchange<List<LdapUser>> getLdapUsers(String query) throws Exception {
        return this.getLdapUsers(query, null, null, null);
    }

    /**
     * Queries LDAP for users matching the given filter under the specified base DN.
     *
     * @param query the LDAP filter string
     * @param base  the LDAP base DN to search from
     * @return a {@link org.chthonios.core.model.RemoteExchange} containing the list of {@link LdapUser} results
     * @throws Exception if the remote LDAP call fails
     */
    public RemoteExchange<List<LdapUser>> getLdapUsers(String query, String base) throws Exception {
        return this.getLdapUsers(query, base, null, null);
    }

    /**
     * Queries LDAP for users matching the given filter with the specified base DN and search scope.
     *
     * @param query the LDAP filter string
     * @param base  the LDAP base DN to search from
     * @param scope the LDAP search scope (e.g., subtree, onelevel)
     * @return a {@link org.chthonios.core.model.RemoteExchange} containing the list of {@link LdapUser} results
     * @throws Exception if the remote LDAP call fails
     */
    public RemoteExchange<List<LdapUser>> getLdapUsers(String query, String base, String scope) throws Exception {
        return this.getLdapUsers(query, base, scope, null);
    }

    /**
     * Queries LDAP for users matching the given filter with full control over base, scope, and page size.
     *
     * @param query    the LDAP filter string
     * @param base     the LDAP base DN to search from, or {@code null} to use the default
     * @param scope    the LDAP search scope, or {@code null} to use the default
     * @param pageSize the page size for paged results, or {@code null} to use the default
     * @return a {@link org.chthonios.core.model.RemoteExchange} containing the sorted list of {@link LdapUser} results
     * @throws Exception if the remote LDAP call fails
     */
    public RemoteExchange<List<LdapUser>> getLdapUsers(String query, String base, String scope, String pageSize) throws Exception {
        var remoteExchange = this.getLdapResults(query, base, scope, pageSize);
        var result = mapToLdapUserList(remoteExchange.getBody());
        result.forEach(ldapUser -> {
            ldapUser.setDirectReports(ldapUser.getDirectReports().stream().sorted(String::compareToIgnoreCase).collect(Collectors.toList()));
            ldapUser.setMemberOf(ldapUser.getMemberOf().stream().sorted(String::compareToIgnoreCase).collect(Collectors.toList()));
        });
        var out = new RemoteExchange<List<LdapUser>>();
        out.setHeaders(remoteExchange.getHeaders());
        out.setBody(result);
        return out;
    }

    /**
     * Queries LDAP for a single user matching the given filter using default base, scope, and page size.
     *
     * @param query the LDAP filter string
     * @return a {@link org.chthonios.core.model.RemoteExchange} containing the matched {@link LdapUser}, or {@code null} if none
     * @throws Exception if the remote LDAP call fails
     */
    public RemoteExchange<LdapUser> getLdapUser(String query) throws Exception {
        return this.getLdapUser(query, null, null, null);
    }

    /**
     * Queries LDAP for a single user matching the given filter under the specified base DN.
     *
     * @param query the LDAP filter string
     * @param base  the LDAP base DN to search from
     * @return a {@link org.chthonios.core.model.RemoteExchange} containing the matched {@link LdapUser}, or {@code null} if none
     * @throws Exception if the remote LDAP call fails
     */
    public RemoteExchange<LdapUser> getLdapUser(String query, String base) throws Exception {
        return this.getLdapUser(query, base, null, null);
    }

    /**
     * Queries LDAP for a single user matching the given filter with the specified base DN and scope.
     *
     * @param query the LDAP filter string
     * @param base  the LDAP base DN to search from
     * @param scope the LDAP search scope
     * @return a {@link org.chthonios.core.model.RemoteExchange} containing the matched {@link LdapUser}, or {@code null} if none
     * @throws Exception if the remote LDAP call fails
     */
    public RemoteExchange<LdapUser> getLdapUser(String query, String base, String scope) throws Exception {
        return this.getLdapUser(query, base, scope, null);
    }

    /**
     * Queries LDAP for a single user matching the given filter with full control over base, scope, and page size.
     * Returns the first (and expected only) result from the result list.
     *
     * @param query    the LDAP filter string
     * @param base     the LDAP base DN to search from, or {@code null} to use the default
     * @param scope    the LDAP search scope, or {@code null} to use the default
     * @param pageSize the page size for paged results, or {@code null} to use the default
     * @return a {@link org.chthonios.core.model.RemoteExchange} containing the matched {@link LdapUser}, or {@code null} if not exactly one result
     * @throws Exception if the remote LDAP call fails
     */
    public RemoteExchange<LdapUser> getLdapUser(String query, String base, String scope, String pageSize) throws Exception {
        var remoteExchange = this.getLdapResults(query, base, scope, pageSize);
        var result = mapToLdapUserList(remoteExchange.getBody());
        LdapUser ldapUser = null;
        if (result.size() == 1) {
            ldapUser = result.get(0);
            ldapUser.setDirectReports(ldapUser.getDirectReports().stream().sorted(String::compareToIgnoreCase).collect(Collectors.toList()));
            ldapUser.setMemberOf(ldapUser.getMemberOf().stream().sorted(String::compareToIgnoreCase).collect(Collectors.toList()));
        }
        var out = new RemoteExchange<LdapUser>();
        out.setHeaders(remoteExchange.getHeaders());
        out.setBody(ldapUser);
        return out;
    }


    /**
     * Queries LDAP for groups matching the given filter using default base, scope, and page size.
     *
     * @param query the LDAP filter string
     * @return a {@link org.chthonios.core.model.RemoteExchange} containing the list of {@link LdapGroup} results
     * @throws Exception if the remote LDAP call fails
     */
    public RemoteExchange<List<LdapGroup>> getLdapGroups(String query) throws Exception {
        return this.getLdapGroups(query, null, null, null);
    }

    /**
     * Queries LDAP for groups matching the given filter under the specified base DN.
     *
     * @param query the LDAP filter string
     * @param base  the LDAP base DN to search from
     * @return a {@link org.chthonios.core.model.RemoteExchange} containing the list of {@link LdapGroup} results
     * @throws Exception if the remote LDAP call fails
     */
    public RemoteExchange<List<LdapGroup>> getLdapGroups(String query, String base) throws Exception {
        return this.getLdapGroups(query, base, null, null);
    }

    /**
     * Queries LDAP for groups matching the given filter with the specified base DN and scope.
     *
     * @param query the LDAP filter string
     * @param base  the LDAP base DN to search from
     * @param scope the LDAP search scope
     * @return a {@link org.chthonios.core.model.RemoteExchange} containing the list of {@link LdapGroup} results
     * @throws Exception if the remote LDAP call fails
     */
    public RemoteExchange<List<LdapGroup>> getLdapGroups(String query, String base, String scope) throws Exception {
        return this.getLdapGroups(query, base, scope, null);
    }

    /**
     * Queries LDAP for groups matching the given filter with full control over base, scope, and page size.
     *
     * @param query    the LDAP filter string
     * @param base     the LDAP base DN to search from, or {@code null} to use the default
     * @param scope    the LDAP search scope, or {@code null} to use the default
     * @param pageSize the page size for paged results, or {@code null} to use the default
     * @return a {@link org.chthonios.core.model.RemoteExchange} containing the list of {@link LdapGroup} results
     * @throws Exception if the remote LDAP call fails
     */
    public RemoteExchange<List<LdapGroup>> getLdapGroups(String query, String base, String scope, String pageSize) throws Exception {
        var remoteExchange = this.getLdapResults(query, base, scope, pageSize);
        var result = mapToLdapGroupList(remoteExchange.getBody());
        var out = new RemoteExchange<List<LdapGroup>>();
        out.setHeaders(remoteExchange.getHeaders());
        out.setBody(result);
        return out;
    }

    /**
     * Queries LDAP for a single group matching the given filter using default base, scope, and page size.
     *
     * @param query the LDAP filter string
     * @return a {@link org.chthonios.core.model.RemoteExchange} containing the matched {@link LdapGroup}, or {@code null} if none
     * @throws Exception if the remote LDAP call fails
     */
    public RemoteExchange<LdapGroup> getLdapGroup(String query) throws Exception {
        return this.getLdapGroup(query, null, null, null);
    }

    /**
     * Queries LDAP for a single group matching the given filter under the specified base DN.
     *
     * @param query the LDAP filter string
     * @param base  the LDAP base DN to search from
     * @return a {@link org.chthonios.core.model.RemoteExchange} containing the matched {@link LdapGroup}, or {@code null} if none
     * @throws Exception if the remote LDAP call fails
     */
    public RemoteExchange<LdapGroup> getLdapGroup(String query, String base) throws Exception {
        return this.getLdapGroup(query, base, null, null);
    }

    /**
     * Queries LDAP for a single group matching the given filter with the specified base DN and scope.
     *
     * @param query the LDAP filter string
     * @param base  the LDAP base DN to search from
     * @param scope the LDAP search scope
     * @return a {@link org.chthonios.core.model.RemoteExchange} containing the matched {@link LdapGroup}, or {@code null} if none
     * @throws Exception if the remote LDAP call fails
     */
    public RemoteExchange<LdapGroup> getLdapGroup(String query, String base, String scope) throws Exception {
        return this.getLdapGroup(query, base, scope, null);
    }

    /**
     * Queries LDAP for a single group matching the given filter with full control over base, scope, and page size.
     *
     * @param query    the LDAP filter string
     * @param base     the LDAP base DN to search from, or {@code null} to use the default
     * @param scope    the LDAP search scope, or {@code null} to use the default
     * @param pageSize the page size for paged results, or {@code null} to use the default
     * @return a {@link org.chthonios.core.model.RemoteExchange} containing the matched {@link LdapGroup}, or {@code null} if not exactly one result
     * @throws Exception if the remote LDAP call fails
     */
    public RemoteExchange<LdapGroup> getLdapGroup(String query, String base, String scope, String pageSize) throws Exception {
        var remoteExchange = this.getLdapResults(query, base, scope, pageSize);
        var result = mapToLdapGroupList(remoteExchange.getBody());
        LdapGroup ldapGroup = null;
        if (result.size() == 1) {
            ldapGroup = result.get(0);
        }
        var out = new RemoteExchange<LdapGroup>();
        out.setHeaders(remoteExchange.getHeaders());
        out.setBody(ldapGroup);
        return out;
    }

    /**
     * Queries LDAP for raw attribute maps matching the given filter using default base, scope, and page size.
     *
     * @param query the LDAP filter string
     * @return a {@link org.chthonios.core.model.RemoteExchange} containing the raw result list
     * @throws Exception if the remote LDAP call fails
     */
    public RemoteExchange<List<Map<String, List<String>>>> getLdapResults(String query) throws Exception {
        return getLdapResults(query, null, null, null);
    }

    /**
     * Queries LDAP for raw attribute maps under the specified base DN.
     *
     * @param query the LDAP filter string
     * @param base  the LDAP base DN to search from
     * @return a {@link org.chthonios.core.model.RemoteExchange} containing the raw result list
     * @throws Exception if the remote LDAP call fails
     */
    public RemoteExchange<List<Map<String, List<String>>>> getLdapResults(String query, String base) throws Exception {
        return getLdapResults(query, base, null, null);
    }

    /**
     * Queries LDAP for raw attribute maps with the specified base DN and scope.
     *
     * @param query the LDAP filter string
     * @param base  the LDAP base DN to search from
     * @param scope the LDAP search scope
     * @return a {@link org.chthonios.core.model.RemoteExchange} containing the raw result list
     * @throws Exception if the remote LDAP call fails
     */
    public RemoteExchange<List<Map<String, List<String>>>> getLdapResults(String query, String base, String scope) throws Exception {
        return getLdapResults(query, base, scope, null);
    }

    /**
     * Queries LDAP for raw attribute maps with full control over base, scope, and page size.
     *
     * @param query    the LDAP filter string
     * @param base     the LDAP base DN to search from, or {@code null} to use the default
     * @param scope    the LDAP search scope, or {@code null} to use the default
     * @param pageSize the page size for paged results, or {@code null} to use the default
     * @return a {@link org.chthonios.core.model.RemoteExchange} containing the raw attribute map list
     * @throws Exception if the remote LDAP call fails
     */
    public RemoteExchange<List<Map<String, List<String>>>> getLdapResults(String query, String base, String scope, String pageSize) throws Exception {
        RemoteExchange<String> remoteExchange = new RemoteExchange<>();
        remoteExchange.setHeader(LDAP_OPERATION, LDAP_OPERATION_SEARCH);
        remoteExchange.setHeader(LDAP_BASE, base);
        remoteExchange.setHeader(LDAP_SCOPE, scope);
        remoteExchange.setHeader(LDAP_PAGE_SIZE, pageSize);
        remoteExchange.setBody(query);
        return request(remoteExchange, new RemoteExchange<List<Map<String, List<String>>>>(), new TypeReference<List<Map<String, List<String>>>>() {
        });
    }

    /**
     * Adds one or more attributes to an LDAP object identified by the given DN.
     *
     * @param objectDn   the distinguished name of the LDAP object to modify
     * @param attributes a map of attribute names to their values to be added
     * @return a {@link org.chthonios.core.model.RemoteExchange} containing a success message
     * @throws Exception if the remote LDAP modification call fails
     */
    public RemoteExchange<String> addLdapAttributes(String objectDn, Map<String, List<String>> attributes) throws Exception {

        RemoteExchange<Map<String, List<String>>> remoteExchange = new RemoteExchange<>();
        remoteExchange.setHeader(LDAP_OPERATION, LDAP_OPERATION_UPDATE_ATTRIBUTE);
        remoteExchange.setHeader(LDAP_OBJECT_DN, objectDn);
        remoteExchange.setHeader(LDAP_MODIFICATION_ACTION, LDAP_MODIFICATION_ACTION_ADD);
        remoteExchange.setBody(attributes);
        return request(remoteExchange, new RemoteExchange<String>(), new TypeReference<String>() {
        });
    }


    /**
     * Removes one or more attributes from an LDAP object identified by the given DN.
     *
     * @param objectDn   the distinguished name of the LDAP object to modify
     * @param attributes a map of attribute names to their values to be removed
     * @return a {@link org.chthonios.core.model.RemoteExchange} containing a success message
     * @throws Exception if the remote LDAP modification call fails
     */
    public RemoteExchange<String> removeLdapAttributes(String objectDn, Map<String, List<String>> attributes) throws Exception {

        RemoteExchange<Map<String, List<String>>> remoteExchange = new RemoteExchange<>();
        remoteExchange.setHeader(LDAP_OPERATION, LDAP_OPERATION_UPDATE_ATTRIBUTE);
        remoteExchange.setHeader(LDAP_OBJECT_DN, objectDn);
        remoteExchange.setHeader(LDAP_MODIFICATION_ACTION, LDAP_MODIFICATION_ACTION_REMOVE);
        remoteExchange.setBody(attributes);
        return request(remoteExchange, new RemoteExchange<String>(), new TypeReference<String>() {
        });
    }

    /**
     * {@inheritDoc}
     */
    @Override
    protected String getRemoteUri() {
        return this.uri;
    }

}



