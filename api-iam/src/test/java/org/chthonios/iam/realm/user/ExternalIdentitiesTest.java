package org.chthonios.iam.realm.user;

import com.unboundid.ldap.listener.InMemoryDirectoryServer;
import com.unboundid.ldap.listener.InMemoryDirectoryServerConfig;
import com.unboundid.ldap.listener.InMemoryListenerConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.RealmProperties;
import org.chthonios.iam.realm.Realms;
import org.chthonios.iam.realm.browser.BrowserSecrets;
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
