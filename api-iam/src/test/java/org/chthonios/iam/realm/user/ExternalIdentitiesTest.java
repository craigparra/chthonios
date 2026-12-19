package org.chthonios.iam.realm.user;

import com.unboundid.ldap.listener.InMemoryDirectoryServer;
import com.unboundid.ldap.listener.InMemoryDirectoryServerConfig;
import com.unboundid.ldap.listener.InMemoryListenerConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.RealmProperties;
import org.chthonios.iam.realm.Realms;
import org.chthonios.iam.realm.browser.BrowserSecrets;
import org.chthonios.iam.realm.browser.InteractiveAudit;
import org.springframework.test.util.ReflectionTestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.ldap.core.support.LdapContextSource;

import java.net.InetAddress;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;

class ExternalFixture {
    static final URI ISSUER = URI.create("https://login.example.org");
    static final Clock NOW = Clock.fixed(Instant.ofEpochSecond(5000), ZoneOffset.UTC);
    static final BrowserSecrets SECRETS = new BrowserSecrets("test-only");
    final HikariDataSource database = IamTestDatabase.migrated();
    final JdbcTemplate jdbc = new JdbcTemplate(database);
    Realm realm = new Realm("corp", null, null, null, new UserChain(List.of()), List.of());
    LdapSource ldap;
    RealmProperties properties;

    @AfterEach void close() {
        database.close();
    }

    ExternalIdentities identities(String... options) {
        var values = new HashMap<String, Object>();
        String prefix = "iam.realms.corp.providers.example.";
        values.put(prefix + "issuer-uri", ISSUER.toString());
        values.put(prefix + "client-id", "application");
        values.put(prefix + "client-secret", "hidden");
        values.put(prefix + "groups-from", "claim");
        values.put(prefix + "admission.allow-all", true);
        for (String option : options) {
            String[] pair = option.split("=", 2);
            values.put(prefix + pair[0], pair[1]);
        }
        properties = new Binder(new MapConfigurationPropertySource(values)).bind("iam", RealmProperties.class).get();
        return new ExternalIdentities(jdbc, properties, new Realms(List.of(realm)), SECRETS, NOW, name -> ldap);
    }

    ProviderAdmission admission(ExternalIdentities identities, Clock clock) {
        return new ProviderAdmission(identities, clock);
    }
}

class ExternalIdentitiesTest extends ExternalFixture {
    static final String TENANT = "11111111-2222-4333-8444-555555555555";
    static final URI ENTRA = URI.create("https://login.microsoftonline.com/" + TENANT + "/v2.0");
    static final String OID = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee";
    static final String OTHER_OID = "99999999-8888-4777-8666-555555555555";

    private ExternalIdentities entra(String... options) {
        var all = new java.util.ArrayList<>(List.of("issuer-uri=" + ENTRA));
        all.addAll(List.of(options));
        return identities(all.toArray(String[]::new));
    }

    private static Map<String, Object> claims(Object... pairs) {
        var claims = new HashMap<String, Object>(Map.of("groups", List.of()));
        for (int i = 0; i < pairs.length; i += 2) {
            claims.put((String) pairs[i], pairs[i + 1]);
        }
        return claims;
    }

    @Test void anEntraSignInRecordsItsObjectIdWhateverTheGroupsComeFrom() {
        var ids = entra();
        var alice = ids.resolve("corp", ENTRA, "alice", claims("oid", OID, "tid", TENANT));
        assertEquals(List.of(new ExternalIdentities.EntraIdentity("example", ENTRA.toString(), TENANT, OID)),
                ids.entra("corp", alice.subject()));
        assertEquals(List.of(), ids.entra("corp", "someone-else"));
        assertEquals(List.of(), ids.entra("elsewhere", alice.subject()));
        var noTid = ids.resolve("corp", ENTRA, "bob", claims("oid", OTHER_OID));
        assertEquals(OTHER_OID, ids.entra("corp", noTid.subject()).getFirst().oid());
    }

    @Test void onlyTheExactEntraIssuerShapeCounts() {
        for (String issuer : List.of(ISSUER.toString(), "https://login.microsoftonline.com/common/v2.0",
                "https://login.microsoftonline.com/" + TENANT + "/v2.0/", "https://login.microsoftonline.com/" + TENANT,
                "http://login.microsoftonline.com/" + TENANT + "/v2.0",
                "https://login.microsoftonline.us/" + TENANT + "/v2.0",
                "https://sts.windows.net/" + TENANT + "/")) {
            var ids = identities("issuer-uri=" + issuer);
            var user = ids.resolve("corp", URI.create(issuer), "gina", claims("oid", OID, "tid", "other"));
            assertEquals(List.of(), ids.entra("corp", user.subject()), issuer);
            jdbc.update("delete from external_identities");
        }
    }

    @Test void anotherTenantIsDenied() {
        var ids = entra();
        for (Object tid : List.of("99999999-2222-4333-8444-555555555555", "", 42, List.of(TENANT))) {
            assertThrows(ProviderAdmission.Denied.class, () ->
                    ids.resolve("corp", ENTRA, "alice", claims("oid", OID, "tid", tid)), String.valueOf(tid));
        }
        assertThrows(ProviderAdmission.Denied.class, () -> ids.resolve("corp", ENTRA, "alice", claims("oid", OID, "tid", null)));
        var upper = ids.resolve("corp", ENTRA, "alice", claims("oid", OID, "tid", TENANT.toUpperCase()));
        assertEquals(TENANT, ids.entra("corp", upper.subject()).getFirst().tenant());
    }

    @Test void aMissingOrMalformedObjectIdIsNotRecordedUnlessGraphNeedsIt() {
        var ids = entra();
        for (Object oid : List.of("not-a-guid", " " + OID, 42, "")) {
            var user = ids.resolve("corp", ENTRA, "m-" + oid, claims("oid", oid, "tid", TENANT));
            assertEquals(List.of(), ids.entra("corp", user.subject()), String.valueOf(oid));
        }
        var missing = ids.resolve("corp", ENTRA, "missing", claims("tid", TENANT));
        assertEquals(List.of(), ids.entra("corp", missing.subject()));
        var graph = entra("groups-from=graph");
        assertThrows(ProviderAdmission.Denied.class, () -> graph.resolve("corp", ENTRA, "g1", claims("oid", "not-a-guid")));
        assertThrows(ProviderAdmission.Denied.class, () -> graph.resolve("corp", ENTRA, "g2", claims()));
        var user = graph.resolve("corp", ENTRA, "g3", claims("oid", OID, "tid", TENANT));
        assertEquals(OID, graph.entra("corp", user.subject()).getFirst().oid());
    }

    /** A link made before object IDs were recorded gains one at its next sign-in, and keeps it. */
    @Test void anExistingLinkGainsItsObjectIdOnceAndNeverAnother() {
        var ids = entra();
        var audit = org.mockito.Mockito.mock(InteractiveAudit.class);
        ReflectionTestUtils.setField(ids, "audit", audit);
        var before = ids.resolve("corp", ENTRA, "alice", claims("tid", TENANT));
        var access = admission(ids, NOW);
        var evidence = access.check(before);
        assertEquals(List.of(), ids.entra("corp", before.subject()));

        org.mockito.Mockito.verify(audit, org.mockito.Mockito.never()).record(eq("link.oid"), any(), any(), any(), any(), any());
        var after = ids.resolve("corp", ENTRA, "alice", claims("oid", OID, "tid", TENANT));
        org.mockito.Mockito.verify(audit).record("link.oid", "corp", before.subject(), null, "success", null);
        assertEquals(before.id(), after.id());
        assertEquals(before.subject(), after.subject());
        assertEquals(OID, ids.entra("corp", after.subject()).getFirst().oid());
        assertEquals(evidence, access.recheck("corp", before.subject(), evidence.version()));
        assertEquals(after.id(), ids.resolve("corp", ENTRA, "alice", claims("oid", OID, "tid", TENANT)).id());

        assertThrows(ProviderAdmission.Denied.class, () ->
                ids.resolve("corp", ENTRA, "alice", claims("oid", OTHER_OID, "tid", TENANT)));
        assertEquals(OID, ids.entra("corp", after.subject()).getFirst().oid());
        org.mockito.Mockito.verify(audit).record(eq("link.oid"), any(), any(), any(), any(), any());
        org.mockito.Mockito.verify(audit).record("link", "corp", before.subject(), null, "success", null);
        org.mockito.Mockito.verifyNoMoreInteractions(audit);
    }

    /** Gaining an object ID never also accepts a change to the rest of the link. */
    @Test void anUpgradeIsRefusedWhenAnythingElseChanged() {
        var ids = entra();
        var before = ids.resolve("corp", ENTRA, "alice", claims("tid", TENANT));
        String context = "link/" + before.id() + "/" + BrowserSecrets.digest("alice");
        var changed = new ExternalIdentities.Binding(null, "another-stable", "another-account", null);
        jdbc.update("update external_identities set binding = ? where id = ?",
                SECRETS.encrypt(context, tools.jackson.databind.json.JsonMapper.builder().build()
                        .writeValueAsBytes(changed)), before.id());
        assertThrows(ProviderAdmission.Denied.class, () ->
                ids.resolve("corp", ENTRA, "alice", claims("oid", OID, "tid", TENANT)));
        String stored = jdbc.queryForObject("select binding from external_identities where id = ?", String.class,
                before.id());
        assertEquals("another-stable", tools.jackson.databind.json.JsonMapper.builder().build()
                .readValue(SECRETS.decrypt(context, stored).orElseThrow(), ExternalIdentities.Binding.class).stable());
        assertEquals(List.of(), ids.entra("corp", before.subject()));
    }

    /** Graph needs an object ID from any issuer, but only an Entra issuer's is listed. */
    @Test void aGraphProviderOutsideEntraRecordsAnObjectIdThatIsNeverListed() {
        String issuer = "https://sts.windows.net/" + TENANT + "/";
        var ids = identities("issuer-uri=" + issuer, "groups-from=graph");
        var user = ids.resolve("corp", URI.create(issuer), "gina", claims("oid", OID));
        assertEquals(List.of(), ids.entra("corp", user.subject()));
        assertThrows(ProviderAdmission.Denied.class, () ->
                ids.resolve("corp", URI.create(issuer), "gina", claims("oid", OTHER_OID)));
        assertEquals(user.id(), ids.resolve("corp", URI.create(issuer), "gina", claims("oid", OID)).id());
    }

    /** A recorded object ID outlives a sign-in without one, unless Graph needs it. */
    @Test void aLaterSignInWithoutAnObjectIdKeepsTheRecordedOne() {
        var ids = entra();
        var first = ids.resolve("corp", ENTRA, "alice", claims("oid", OID, "tid", TENANT));
        var access = admission(ids, NOW);
        for (var later : List.of(claims("tid", TENANT), claims("oid", "not-a-guid"))) {
            var user = ids.resolve("corp", ENTRA, "alice", later);
            assertEquals(first.id(), user.id());
            assertEquals(first.subject(), user.subject());
            var evidence = access.check(user);
            assertEquals(evidence, access.recheck("corp", user.subject(), evidence.version()));
            assertEquals(OID, ids.entra("corp", user.subject()).getFirst().oid());
        }
        assertThrows(ProviderAdmission.Denied.class, () ->
                ids.resolve("corp", ENTRA, "alice", claims("oid", OTHER_OID, "tid", TENANT)));
        assertEquals(OID, ids.entra("corp", first.subject()).getFirst().oid());

        var graph = entra("groups-from=graph");
        var graphed = graph.resolve("corp", ENTRA, "gina", claims("oid", OID));
        assertThrows(ProviderAdmission.Denied.class, () -> graph.resolve("corp", ENTRA, "gina", claims()));
        assertThrows(ProviderAdmission.Denied.class, () -> graph.resolve("corp", ENTRA, "gina", claims("oid", OTHER_OID)));
        assertEquals(graphed.id(), graph.resolve("corp", ENTRA, "gina", claims("oid", OID)).id());
    }

    @Test void aDisabledProviderListsNothing() {
        var user = entra().resolve("corp", ENTRA, "alice", claims("oid", OID));
        assertEquals(List.of(), entra("enabled=false").entra("corp", user.subject()));
    }


    @Test void concurrentFirstSignInKeepsOneLinkAcrossReplicas() throws Exception {
        var first = identities();
        var second = identities();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var results = IntStream.range(0, 10).mapToObj(i -> pool.submit(() ->
                    (i % 2 == 0 ? first : second).resolve("corp", ISSUER, "alice", Map.of("groups", List.of())))).toList();
            var user = results.getFirst().get();
            for (var result : results) {
                assertEquals(user.id(), result.get().id());
                assertEquals(user.subject(), result.get().subject());
            }
            assertThrows(SourceUnavailableException.class, () ->
                    new GroupService(java.time.Duration.ofMinutes(1), 10).groups(realm, user.subject()));
            assertNotEquals(user.id(), first.resolve("corp", ISSUER, "Alice", Map.of("groups", List.of())).id());
        }
    }

    private static final String[] MAPPED = {"groups-from=claim", "ldap.claim=employee_number",
            "ldap.attribute=employeeNumber", "ldap.link=true"};

    private InMemoryDirectoryServer directoryWithAlice() throws Exception {
        var config = new InMemoryDirectoryServerConfig("dc=test");
        config.setSchema(null);
        config.setListenerConfigs(InMemoryListenerConfig.createLDAPConfig("ldap", InetAddress.getLoopbackAddress(), 0, null));
        var server = new InMemoryDirectoryServer(config);
        server.startListening();
        server.add("dn: dc=test", "objectClass: domain");
        server.add("dn: uid=alice,dc=test", "objectClass: person", "uid: alice", "employeeNumber: 42");
        var context = new LdapContextSource();
        context.setUrl("ldap://localhost:" + server.getListenPort());
        context.afterPropertiesSet();
        ldap = new LdapSource(context, new LdapSource.Settings(List.of("dc=test"), null, "uid", "dc=test", "member", false));
        realm = new Realm("corp", null, null, null, new UserChain(List.of(ldap)), List.of());
        return server;
    }

    /** A username given to another person must never bring the previous holder's object ID with it. */
    @Test void aReusedUsernameNeverListsItsPreviousHolder() throws Exception {
        var server = directoryWithAlice();
        try {
            var ids = entra(MAPPED);
            assertEquals("alice", ids.resolve("corp", ENTRA, "first", claims("oid", OID, "employee_number", "42")).subject());
            assertEquals(OID, ids.entra("corp", "alice").getFirst().oid());

            // The first holder has left, and the name belongs to someone with another number.
            server.delete("uid=alice,dc=test");
            server.add("dn: uid=alice,dc=test", "objectClass: person", "uid: alice", "employeeNumber: 77");
            assertEquals(List.of(), ids.entra("corp", "alice"));

            // The first holder was renamed, so the number maps to another account.
            server.add("dn: uid=alicia,dc=test", "objectClass: person", "uid: alicia", "employeeNumber: 42");
            assertEquals(List.of(), ids.entra("corp", "alice"));

            // The new holder's own link is listed without the first holder's.
            ids.resolve("corp", ENTRA, "second", claims("oid", OTHER_OID, "employee_number", "77"));
            assertEquals(List.of(OTHER_OID), ids.entra("corp", "alice").stream()
                    .map(ExternalIdentities.EntraIdentity::oid).toList());
        } finally {
            server.shutDown(true);
        }
    }

    @Test void aChangedMappingListsNothing() throws Exception {
        var server = directoryWithAlice();
        try {
            entra(MAPPED).resolve("corp", ENTRA, "first", claims("oid", OID, "employee_number", "42"));
            assertEquals(1, entra(MAPPED).entra("corp", "alice").size());
            assertEquals(List.of(), entra().entra("corp", "alice"));
            assertEquals(List.of(), entra("ldap.claim=employee_number", "ldap.attribute=employeeNumber")
                    .entra("corp", "alice"));
            var unmapped = entra().resolve("corp", ENTRA, "unmapped", claims("oid", OTHER_OID));
            assertEquals(List.of(), entra(MAPPED).entra("corp", unmapped.subject()));
        } finally {
            server.shutDown(true);
        }
    }

    @Test void onlyMappedLinksAskTheDirectoryAndNoConnectionIsHeldMeanwhile() throws Exception {
        var server = directoryWithAlice();
        try {
            var calls = new java.util.concurrent.atomic.AtomicInteger();
            entra(MAPPED).resolve("corp", ENTRA, "first", claims("oid", OID, "employee_number", "42"));
            var mapped = new ExternalIdentities(jdbc, properties, new Realms(List.of(realm)), SECRETS, NOW, name -> {
                calls.incrementAndGet();
                assertEquals(0, database.getHikariPoolMXBean().getActiveConnections());
                return ldap;
            });
            assertEquals(1, mapped.entra("corp", "alice").size());
            assertEquals(1, calls.get());

            var user = entra().resolve("corp", ENTRA, "unmapped", claims("oid", OTHER_OID));
            var unmapped = new ExternalIdentities(jdbc, properties, new Realms(List.of(realm)), SECRETS, NOW, name -> {
                throw new AssertionError("An unmapped link needs no directory");
            });
            assertEquals(1, unmapped.entra("corp", user.subject()).size());
        } finally {
            server.shutDown(true);
        }
        assertThrows(SourceUnavailableException.class, () -> entra(MAPPED).entra("corp", "alice"));
    }

    @Test void emailCannotLinkOrAdmit() throws Exception {
        var config = new InMemoryDirectoryServerConfig("dc=test");
        config.setSchema(null);
        config.setListenerConfigs(InMemoryListenerConfig.createLDAPConfig("ldap", InetAddress.getLoopbackAddress(), 0, null));
        var server = new InMemoryDirectoryServer(config);
        server.startListening();
        try {
            server.add("dn: dc=test", "objectClass: domain");
            server.add("dn: uid=Alice,dc=test", "objectClass: person", "uid: Alice", "employeeNumber: 42", "mail: a@test");
            server.add("dn: cn=team,dc=test", "objectClass: group", "member: uid=Alice,dc=test");
            server.add("dn: cn=ops,dc=test", "objectClass: group", "member: cn=team,dc=test");
            var context = new LdapContextSource();
            context.setUrl("ldap://localhost:" + server.getListenPort());
            context.afterPropertiesSet();
            ldap = new LdapSource(context, new LdapSource.Settings(List.of("dc=test"), null, "uid", "dc=test", "member", false));
            realm = new Realm("corp", null, null, null, new UserChain(List.of(ldap)), List.of());
            var claims = Map.<String,Object>of("email", "a@test", "employee_number", "42", "groups", List.of());
            var separate = identities().resolve("corp", ISSUER, "Alice", claims);
            assertNotEquals("Alice", separate.subject());
            assertTrue(realm.users().find(separate.subject()).isEmpty());
            for (String alias : List.of("nickname", "sid")) {
                var unsafe = identities("groups-from=ldap", "ldap.claim=" + alias, "ldap.attribute=employeeNumber",
                        "ldap.link=true");
                assertThrows(ProviderAdmission.Denied.class, () ->
                        unsafe.resolve("corp", ISSUER, "alias", Map.of(alias, "42")));
            }
            var linked = identities("groups-from=ldap", "ldap.claim=employee_number", "ldap.attribute=employeeNumber", "ldap.link=true");
            var alice = linked.resolve("corp", ISSUER, "one", claims);
            assertEquals("Alice", alice.subject());
            assertThrows(ProviderAdmission.Denied.class, () -> linked.resolve("corp", ISSUER, "Alice", claims));
            var distinct = identities("groups-from=ldap", "ldap.claim=employee_number", "ldap.attribute=employeeNumber");
            var user = distinct.resolve("corp", ISSUER, "two", claims);
            assertNotEquals("Alice", user.subject());
            var admission = admission(distinct, NOW);
            var evidence = admission.check(user);
            assertEquals(Set.of("ops", "team"), admission.resolve(evidence.version()).groups().get());
            var later = admission(distinct, Clock.offset(NOW, java.time.Duration.ofHours(2)));
            assertEquals(evidence, later.recheck("corp", user.subject(), evidence.version()));
            assertThrows(ProviderAdmission.Denied.class, () ->
                    linked.resolve("corp", ISSUER, "one", Map.of("employee_number", "unmatched")));
            server.add("dn: uid=Bob,dc=test", "objectClass: person", "uid: Bob", "employeeNumber: 42");
            assertThrows(ProviderAdmission.Denied.class, () -> linked.resolve("corp", ISSUER, "one", claims));
            assertThrows(ProviderAdmission.Denied.class, () -> later.recheck("corp", user.subject(), evidence.version()));
        } finally {
            server.shutDown(true);
        }
    }
}
