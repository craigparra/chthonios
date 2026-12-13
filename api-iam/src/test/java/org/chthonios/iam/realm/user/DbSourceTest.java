package org.chthonios.iam.realm.user;

import com.zaxxer.hikari.HikariDataSource;
import org.chthonios.iam.realm.access.Grant;
import org.chthonios.iam.realm.access.RealmClient;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DbSourceTest {

    private final PasswordEncoder encoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();
    private HikariDataSource dataSource;
    private JdbcTemplate jdbc;
    private DbSource source;
    private DbSource partners;

    @BeforeEach
    void setUp() {
        dataSource = IamTestDatabase.migrated();
        jdbc = new JdbcTemplate(dataSource);
        source = new DbSource(jdbc, "default");
        partners = new DbSource(jdbc, "partners");
    }

    @AfterEach
    void tearDown() {
        dataSource.close();
    }

    private void user(String realm, String username, String hash, boolean serviceAccount) {
        jdbc.update("insert into realm_users (realm, username_key, username, password_hash, service_account, "
                        + "display_name, email) values (?,?,?,?,?,?,?)", realm, username.toLowerCase(), username, hash,
                serviceAccount, "Name of " + username, username + "@example.org");
    }

    private long grant(String realm, String kind, String name, String audience, String... scopes) {
        jdbc.update("insert into realm_grants (realm, kind, name, audience) values (?,?,?,?)", realm, kind, name,
                audience);
        Long id = jdbc.queryForObject("select id from realm_grants where realm=? and kind=? and name=? and audience=?",
                Long.class, realm, kind, name, audience);
        for (String scope : scopes) {
            jdbc.update("insert into realm_grant_scopes (grant_id, scope) values (?,?)", id, scope);
        }
        return id;
    }

    @Test
    void findsAUserWhateverTheCaseAndChecksTheirPassword() {
        user("default", "Bob", encoder.encode("bobpass"), false);
        user("default", "svc", encoder.encode("svcpass"), true);

        RealmUser found = source.find("BOB").orElseThrow();
        assertEquals("Bob", found.username());
        assertEquals("db", found.source());
        assertFalse(found.serviceAccount());
        assertEquals("Name of Bob", found.displayName());
        assertEquals("Bob@example.org", found.email());
        assertTrue(source.find("svc").orElseThrow().serviceAccount());
        assertTrue(source.find("nobody").isEmpty());
        assertTrue(source.find(null).isEmpty());

        assertTrue(source.passwordMatches(found, "bobpass"));
        assertFalse(source.passwordMatches(found, "wrong"));
        assertTrue(source.groups(found).isEmpty());
    }

    @Test
    void aUserWithoutAPasswordCannotSignInWithOne() {
        user("default", "nopass", null, false);
        RealmUser found = source.find("nopass").orElseThrow();
        assertFalse(source.passwordMatches(found, "anything"));
        assertFalse(source.passwordMatches(found, "null"));
    }

    @Test
    void aStoredValueThatIsNotAHashNeverMatches() {
        user("default", "plain", "hunter2", false);
        user("default", "noop", "{noop}hunter2", false);
        user("default", "ldap", "{ldap}hunter2", false);
        user("default", "broken", "{bcrypt}hunter2", false);
        user("default", "unknown", "{nope}hunter2", false);
        String salt = "yZrpcI+NtpYtkoUurD64UQ$ZxEsCSsU+LNX+9qkikpwJorDdRWoKQ6qecTIWj2A254";
        user("default", "noiterations", "{argon2}$argon2id$v=19$m=16,t=0,p=1$" + salt, false);
        user("default", "nolanes", "{argon2}$argon2id$v=19$m=16,t=1,p=0$" + salt, false);
        user("default", "oldversion", "{argon2}$argon2id$v=7$m=16,t=1,p=1$" + salt, false);
        for (String name : List.of("plain", "noop", "ldap", "broken", "unknown", "noiterations", "nolanes",
                "oldversion")) {
            assertFalse(source.passwordMatches(source.find(name).orElseThrow(), "hunter2"), name);
        }
    }

    @Test
    void nothingLeaksBetweenRealms() {
        user("default", "bob", encoder.encode("defaultpass"), false);
        user("partners", "bob", encoder.encode("partnerpass"), true);
        jdbc.update("insert into realm_groups (realm, name) values ('default','staff'), ('partners','staff')");
        jdbc.update("insert into realm_group_members (realm, group_name, username_key) values ('default','staff','bob')");
        grant("default", "group", "staff", "aud", "a:read");
        grant("partners", "group", "staff", "aud", "a:write");
        grant("default", "user", "bob", "aud", "d:only");
        grant("partners", "user", "bob", "aud", "p:only");
        jdbc.update("insert into realm_clients (realm, client_id, secret_hash, acts_for_users) values "
                + "('default','svc','" + encoder.encode("one") + "', false), "
                + "('partners','svc','" + encoder.encode("two") + "', true)");
        jdbc.update("insert into realm_client_access (realm, client_id, kind, name) values "
                + "('default','svc','audience','aud-d'), ('partners','svc','audience','aud-p'), "
                + "('partners','svc','scope','iam:groups')");

        assertTrue(source.passwordMatches(source.find("bob").orElseThrow(), "defaultpass"));
        assertFalse(source.passwordMatches(source.find("bob").orElseThrow(), "partnerpass"));
        assertTrue(partners.passwordMatches(partners.find("bob").orElseThrow(), "partnerpass"));
        assertTrue(partners.find("bob").orElseThrow().serviceAccount());

        assertEquals(Set.of("staff"), source.groupsListing("bob"));
        assertTrue(partners.groupsListing("bob").isEmpty());

        assertEquals(Set.of("a:read"), scopesOf(source.grants("bob", Set.of("staff")), "group"));
        assertEquals(Set.of("d:only"), scopesOf(source.grants("bob", Set.of("staff")), "user"));
        assertEquals(Set.of("p:only"), scopesOf(partners.grants("bob", Set.of()), "user"));

        RealmClient one = source.client("svc").orElseThrow();
        assertEquals(Set.of("aud-d"), one.audiences());
        assertEquals(Set.of(), one.scopes());
        assertFalse(one.actsForUsers());
        RealmClient two = partners.client("svc").orElseThrow();
        assertEquals(Set.of("aud-p"), two.audiences());
        assertEquals(Set.of("iam:groups"), two.scopes());
        assertTrue(two.actsForUsers());
        assertTrue(source.client("SVC").isEmpty());
        assertTrue(source.client("other").isEmpty());
    }

    private static Set<String> scopesOf(List<Grant> grants, String kind) {
        Set<String> scopes = new HashSet<>();
        grants.stream().filter(g -> kind.equals("user") ? g.user() != null : g.group() != null)
                .forEach(g -> scopes.addAll(g.scopes()));
        return scopes;
    }

    @Test
    void returnsGrantsForTheUserAndTheirGroupsOnly() {
        grant("default", "user", "bob", "aud", "u:one", "u:two");
        grant("default", "user", "alice", "aud", "alice:only");
        grant("default", "group", "staff", "aud", "g:staff");
        grant("default", "group", "other", "aud", "g:other");
        grant("default", "group", "staff", "aud2", "g:aud2");

        List<Grant> grants = source.grants("BOB", Set.of("staff"));
        assertEquals(3, grants.size());
        assertTrue(grants.contains(new Grant("bob", null, "aud", Set.of("u:one", "u:two"))));
        assertTrue(grants.contains(new Grant(null, "staff", "aud", Set.of("g:staff"))));
        assertTrue(grants.contains(new Grant(null, "staff", "aud2", Set.of("g:aud2"))));
        assertTrue(source.grants("nobody", Set.of()).isEmpty());
        assertTrue(source.grants("nobody", null).isEmpty());
    }

    @Test
    void aGrantWithNoScopesIsStillAGrant() {
        grant("default", "group", "staff", "aud");
        assertEquals(List.of(new Grant(null, "staff", "aud", Set.of())), source.grants("bob", Set.of("staff")));
    }

    @Test
    void manyThousandsOfGroupsAreMatchedWithoutAParameterEach() {
        Set<String> groups = new HashSet<>();
        for (int i = 0; i < 5000; i++) {
            groups.add("group-" + i);
        }
        grant("default", "group", "group-4999", "aud", "last");
        grant("default", "group", "group-0", "aud", "first");
        grant("default", "group", "unlisted", "aud", "never");

        List<Grant> grants = source.grants("bob", groups);
        assertEquals(Set.of("last", "first"), scopesOf(grants, "group"));
    }

    @Test
    void manyThousandsOfGroupGrantsAreRead() {
        for (int i = 0; i < 3000; i++) {
            grant("default", "group", "group-" + i, "aud", "scope-" + i);
        }
        assertEquals(Set.of("scope-2999"), scopesOf(source.grants("bob", Set.of("group-2999")), "group"));
    }

    @Test
    void aDatabaseFailureIsSourceUnavailable() {
        user("default", "bob", encoder.encode("bobpass"), false);
        RealmUser bob = source.find("bob").orElseThrow();
        dataSource.close();

        assertThrows(SourceUnavailableException.class, () -> source.find("bob"));
        assertThrows(SourceUnavailableException.class, () -> source.passwordMatches(bob, "bobpass"));
        assertThrows(SourceUnavailableException.class, () -> source.groupsListing("bob"));
        assertThrows(SourceUnavailableException.class, () -> source.grants("bob", Set.of("g")));
        assertThrows(SourceUnavailableException.class, () -> source.client("svc"));
    }

    @Test
    void aMissingTableIsSourceUnavailable() {
        try (HikariDataSource unmigrated = IamTestDatabase.empty()) {
            DbSource bare = new DbSource(new JdbcTemplate(unmigrated), "default");
            assertThrows(SourceUnavailableException.class, () -> bare.find("bob"));
        }
    }

    @Test
    void onlyOneKeyCanBeActiveForARealmAndAlgorithmButRetiredKeysAreUnlimited() {
        String insert = "insert into realm_keys (kid, realm, algorithm, public_jwk, private_jwk, salt, created, retired, "
                + "active) values (?, 'default', 'RS256', 'p', 'q', 's', current_timestamp, ?, ?)";
        jdbc.update(insert, "k1", null, true);
        jdbc.update(insert, "k2", java.sql.Timestamp.from(java.time.Instant.now()), null);
        jdbc.update(insert, "k3", java.sql.Timestamp.from(java.time.Instant.now()), null);
        assertThrows(org.springframework.dao.DuplicateKeyException.class, () -> jdbc.update(insert, "k4", null, true));
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
                () -> jdbc.update(insert, "k5", null, false));
    }

    @Test
    void existingTokensBecomeDefaultRealmTokensWithTheirLimits() {
        try (HikariDataSource old = IamTestDatabase.empty()) {
            Flyway.configure().dataSource(old).locations(IamTestDatabase.LOCATION).target("1.7.0.001").load().migrate();
            JdbcTemplate oldJdbc = new JdbcTemplate(old);
            oldJdbc.update("insert into tokens (id, subject, name, digest, expires, revoked) values (?,?,?,?,?,?)",
                    "t1", "bob", "my pat", "digest", 4102444800L, false);

            Flyway.configure().dataSource(old).locations(IamTestDatabase.LOCATION).load().migrate();

            Map<String, Object> row = oldJdbc.queryForMap(
                    "select realm, scopes_from_audience, groups_limited, subject from tokens where id = 't1'");
            assertEquals("default", row.get("REALM"));
            assertEquals(true, row.get("SCOPES_FROM_AUDIENCE"));
            assertEquals(true, row.get("GROUPS_LIMITED"));
            assertEquals("bob", row.get("SUBJECT"));
            oldJdbc.update("insert into token_scopes (id, scope) values ('t1', 'iac:read')");
            // The previous release writes tokens without the new columns and must keep working.
            oldJdbc.update("insert into tokens (id, subject, name, digest, expires, revoked) values (?,?,?,?,?,?)",
                    "t2", "bob", "second", "digest2", 4102444800L, false);
            assertEquals("default", oldJdbc.queryForObject("select realm from tokens where id = 't2'", String.class));
        }
    }
}
