package org.chthonios.ldap;

import org.chthonios.core.model.RemoteExchange;
import org.chthonios.ldap.model.LdapGroup;
import org.chthonios.ldap.model.LdapUser;
import org.chthonios.ldap.sdk.Ldap;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.*;

import static org.chthonios.core.bus.Headers.CLUSTER_PASSPHRASE;
import static org.chthonios.core.bus.Headers.LDAP_OPERATION;
import static org.chthonios.core.bus.Headers.LDAP_OPERATION_SEARCH;
import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.assertj.core.api.Assertions.assertThat;

@ActiveProfiles(PROFILE_IN_MEMORY)
@SpringBootTest(properties = {"chthonios.adapter.ldap.api.path=ldap", "chthonios.cluster.passphrase=test-peer"})
public class LdapTest {

    @Autowired
    Ldap ldapServiceAdapter;

    /**
     * Sends the same search twice. The anonymous POST receives HTTP 401 and the authenticated
     * POST returns the matching entry from the embedded directory.
     *
     * @param context LDAP application context serving the exchange endpoint
     * @throws Exception if the search request cannot be processed
     */
    @Test
    void exchangeSearchRequiresPeerCredentialAndReturnsDirectoryResults(@Autowired WebApplicationContext context) throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context).build();
        var search = post("/ldap/exchange/ldap").header(LDAP_OPERATION, LDAP_OPERATION_SEARCH)
                .contentType("application/json").content("\"uid=bob\"");
        mvc.perform(search).andExpect(status().isUnauthorized());
        mvc.perform(search.header(CLUSTER_PASSPHRASE, "test-peer"))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].uid[0]").value("bob"));
    }

    // ─── getLdapResults ───────────────────────────────────────────────────────

    @Test
    void testGetLdapResults_return_succeed() throws Exception {
        RemoteExchange<List<Map<String,List<String>>>> response = ldapServiceAdapter.getLdapResults("uid=bob");
        assertThat(response.getBody().get(0).get("uid").get(0)).isEqualTo("bob");
    }

    // ─── getLdapUsers ─────────────────────────────────────────────────────────

    @Test
    void testGetLdapUsers_matchingFilter_returnsList() throws Exception {
        RemoteExchange<List<LdapUser>> response = ldapServiceAdapter.getLdapUsers("uid=alice");
        assertThat(response.getBody()).isNotEmpty();
        // inetOrgPerson entry has sn=Johnson; mapper picks up 'sn' field
        assertThat(response.getBody().get(0).getSn()).isEqualTo("Johnson");
    }

    @Test
    void testGetLdapUsers_withBase_returnsUserInBase() throws Exception {
        RemoteExchange<List<LdapUser>> response = ldapServiceAdapter.getLdapUsers(
                "uid=bob", "ou=people,dc=dev,dc=chthonios,dc=org");
        assertThat(response.getBody()).isNotEmpty();
        assertThat(response.getBody().get(0).getSn()).isEqualTo("Hamilton");
    }

    @Test
    void testGetLdapUsers_noMatch_returnsEmptyList() throws Exception {
        RemoteExchange<List<LdapUser>> response = ldapServiceAdapter.getLdapUsers("uid=nosuchuser");
        assertThat(response.getBody()).isEmpty();
    }

    // ─── getLdapUser ──────────────────────────────────────────────────────────

    @Test
    void testGetLdapUser_exactMatch_returnsUser() throws Exception {
        RemoteExchange<LdapUser> response = ldapServiceAdapter.getLdapUser("uid=charlie");
        assertThat(response.getBody()).isNotNull();
        // charlie has sn=Brown
        assertThat(response.getBody().getSn()).isEqualTo("Brown");
    }

    @Test
    void testGetLdapUser_multipleMatches_returnsNull() throws Exception {
        // uid=* matches more than one user → result.size() != 1 → body is null
        RemoteExchange<LdapUser> response = ldapServiceAdapter.getLdapUser("uid=*");
        assertThat(response.getBody()).isNull();
    }

    @Test
    void testGetLdapUser_noMatch_returnsNull() throws Exception {
        RemoteExchange<LdapUser> response = ldapServiceAdapter.getLdapUser("uid=ghost");
        assertThat(response.getBody()).isNull();
    }

    // ─── getLdapGroups ────────────────────────────────────────────────────────

    @Test
    void testGetLdapGroups_matchingFilter_returnsList() throws Exception {
        RemoteExchange<List<LdapGroup>> response = ldapServiceAdapter.getLdapGroups("cn=developers");
        assertThat(response.getBody()).isNotEmpty();
        assertThat(response.getBody().get(0).getCn()).isEqualTo("developers");
    }

    @Test
    void testGetLdapGroups_withBase_returnsGroupsInBase() throws Exception {
        RemoteExchange<List<LdapGroup>> response = ldapServiceAdapter.getLdapGroups(
                "cn=managers", "ou=groups,dc=dev,dc=chthonios,dc=org");
        assertThat(response.getBody()).isNotEmpty();
        assertThat(response.getBody().get(0).getCn()).isEqualTo("managers");
    }

    @Test
    void testGetLdapGroups_noMatch_returnsEmptyList() throws Exception {
        RemoteExchange<List<LdapGroup>> response = ldapServiceAdapter.getLdapGroups("cn=nosuchgroup");
        assertThat(response.getBody()).isEmpty();
    }

    // ─── getLdapGroup ─────────────────────────────────────────────────────────

    @Test
    void testGetLdapGroup_exactMatch_returnsGroup() throws Exception {
        RemoteExchange<LdapGroup> response = ldapServiceAdapter.getLdapGroup("cn=testers");
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getCn()).isEqualTo("testers");
    }

    @Test
    void testGetLdapGroup_noMatch_returnsNull() throws Exception {
        RemoteExchange<LdapGroup> response = ldapServiceAdapter.getLdapGroup("cn=nosuchgroup");
        assertThat(response.getBody()).isNull();
    }

    // ─── addLdapAttributes ────────────────────────────────────────────────────

    @Test
    void testUpdateLdapAttributes_AddMember_Succeeds() throws Exception {
        String groupDn = "cn=developers,ou=groups,dc=dev,dc=chthonios,dc=org";
        String userDn = "uid=charlie,ou=people,dc=dev,dc=chthonios,dc=org";

        Map<String, List<String>> attributes = new HashMap<>();
        attributes.put("uniqueMember", Collections.singletonList(userDn));

        RemoteExchange<String> response =
                ldapServiceAdapter.addLdapAttributes(groupDn, attributes);

        assertThat(response).isNotNull();
        assertThat(response.getBody()).isNotNull();

        RemoteExchange<List<Map<String, List<String>>>> groupResponse =
                ldapServiceAdapter.getLdapResults("cn=developers");

        List<String> members = groupResponse.getBody().get(0).get("uniqueMember");
        assertThat(members).contains(userDn);
    }

    @Test
    void testUpdateLdapAttributes_UpdateUserDescription_Succeeds() throws Exception {
        String userDn = "uid=alice,ou=people,dc=dev,dc=chthonios,dc=org";
        String newDescription = "Updated description for Alice - Senior Product Manager";

        Map<String, List<String>> attributes = new HashMap<>();
        attributes.put("description", Collections.singletonList(newDescription));

        RemoteExchange<String> response =
                ldapServiceAdapter.addLdapAttributes(userDn, attributes);

        assertThat(response).isNotNull();
        assertThat(response.getBody()).isNotNull();

        RemoteExchange<List<Map<String, List<String>>>> userResponse =
                ldapServiceAdapter.getLdapResults("uid=alice");

        List<String> descriptions = userResponse.getBody().get(0).get("description");
        assertThat(descriptions).contains(newDescription);

        // Clean up
        Map<String, List<String>> cleanup = new HashMap<>();
        cleanup.put("description", Collections.singletonList(newDescription));
        ldapServiceAdapter.removeLdapAttributes(userDn, cleanup);
    }

    // ─── removeLdapAttributes ─────────────────────────────────────────────────

    @Test
    void testRemoveLdapAttributes_RemovesAddedAttribute() throws Exception {
        String userDn = "uid=dave,ou=people,dc=dev,dc=chthonios,dc=org";
        String description = "Temporary test description for Dave";

        // Add first
        Map<String, List<String>> addAttrs = new HashMap<>();
        addAttrs.put("description", Collections.singletonList(description));
        ldapServiceAdapter.addLdapAttributes(userDn, addAttrs);

        // Verify it was added
        RemoteExchange<List<Map<String, List<String>>>> afterAdd =
                ldapServiceAdapter.getLdapResults("uid=dave");
        assertThat(afterAdd.getBody().get(0).get("description")).contains(description);

        // Remove it
        Map<String, List<String>> removeAttrs = new HashMap<>();
        removeAttrs.put("description", Collections.singletonList(description));
        RemoteExchange<String> removeResponse =
                ldapServiceAdapter.removeLdapAttributes(userDn, removeAttrs);
        assertThat(removeResponse).isNotNull();

        // Verify it was removed
        RemoteExchange<List<Map<String, List<String>>>> afterRemove =
                ldapServiceAdapter.getLdapResults("uid=dave");
        List<String> descriptions = afterRemove.getBody().get(0).get("description");
        assertThat(descriptions == null || !descriptions.contains(description)).isTrue();
    }
}
