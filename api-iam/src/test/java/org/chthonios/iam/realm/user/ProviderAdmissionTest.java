package org.chthonios.iam.realm.user;

import com.github.benmanes.caffeine.cache.Ticker;
import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.RealmProperties.DirectoryMapping;
import org.chthonios.iam.realm.RealmProperties.GroupSettings;
import org.chthonios.iam.realm.RealmProperties.RealmSettings;
import org.chthonios.iam.realm.RealmsConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ProviderAdmissionTest extends ExternalFixture {
    @Test void missingProductionAdmissionRejectsStartup() {
        String root = "chthonios.service.iam.";
        String provider = root + "realms.corp.providers.example.";
        var runner = new ApplicationContextRunner().withUserConfiguration(RealmsConfiguration.class)
                .withBean("db", UserSourceFactory.class, () -> new DbSourceFactory(jdbc) {})
                .withPropertyValues(root + "base-url=https://iam.example", root + "realms.default.sources=db",
                        root + "realms.corp.sources=db", provider + "client-id=app", provider + "client-secret=secret",
                        provider + "issuer-uri=" + ISSUER, provider + "groups-from=claim");
        runner.run(context -> assertTrue(context.getStartupFailure().toString().contains("admission")));
        runner.withPropertyValues(provider + "admission.allow-all=true").run(context -> assertNull(context.getStartupFailure()));
        runner.withPropertyValues("spring.profiles.active=in-memory").run(context -> assertNull(context.getStartupFailure()));
    }

    @Test void twoSnapshotsForSameSubjectStaySeparateAndExpire() {
        var ids = identities();
        var access = admission(ids, NOW);
        var first = ids.resolve("corp", ISSUER, "one", Map.of("groups", List.of("ops")));
        var one = access.check(first);
        var two = access.check(ids.resolve("corp", ISSUER, "one", Map.of("groups", List.of("dev"))));
        var replica = admission(identities(), NOW);
        var service = new GroupService(Duration.ofHours(1), 100, Ticker.systemTicker(), NOW, replica);
        assertEquals(Set.of("ops"), service.groups(realm, first.subject(), one.version()));
        assertEquals(Set.of("dev"), service.groups(realm, first.subject(), two.version()));
        assertEquals(Set.of("ops"), service.groups(realm, first.subject(), one.version()));
        assertEquals(NOW.instant().plusSeconds(300), one.validUntil());
        var stale = admission(ids, Clock.offset(NOW, Duration.ofMinutes(5)));
        assertThrows(ProviderAdmission.ReauthenticationRequired.class, () -> stale.check(first));
        assertThrows(ProviderAdmission.ReauthenticationRequired.class,
                () -> stale.recheck("corp", first.subject(), one.version()));
        assertThrows(ProviderAdmission.Denied.class, () -> replica.recheck("corp", "other", one.version()));
        jdbc.update("update external_identities set subject = ? where id = ?", "other", first.id());
        assertThrows(ProviderAdmission.Denied.class, () -> replica.recheck("corp", "other", one.version()));
        jdbc.update("update external_identities set subject = ? where id = ?", first.subject(), first.id());
        var disabled = admission(identities("enabled=false"), NOW);
        assertThrows(ProviderAdmission.Denied.class, () -> disabled.recheck("corp", first.subject(), one.version()));
    }

    @Test void mutableDirectoryAliasesAreRejected() {
        assertFalse(LdapLink.valid(new DirectoryMapping("email", "mail", true)));
        assertFalse(LdapLink.valid(new DirectoryMapping("name", "objectSid", true)));
        for (String attribute : List.of("display-name", "mailAlternateAddress", "employeeNumber")) {
            assertFalse(LdapLink.valid(new DirectoryMapping("onprem_sid", attribute, true)));
        }
        for (String claim : List.of("nickname", "sid", "email", "preferred_username")) {
            assertFalse(LdapLink.valid(new DirectoryMapping(claim, "objectSid", true)));
        }
        assertTrue(LdapLink.valid(new DirectoryMapping("employee_number", "employeeNumber", false)));
        assertTrue(LdapLink.valid(new DirectoryMapping("onprem_sid", "objectSid", true)));
    }

    @Test void localGroupCountsOnlyAfterUpstreamAdmission() {
        var ids = identities("admission.allow-all=false", "admission.allowed-groups=ops");
        var user = ids.resolve("corp", ISSUER, "one", Map.of("groups", List.of("dev")));
        var local = new FileSource("test", new RealmSettings(null, null, null, null,
                List.of(new GroupSettings("ops", List.of(user.subject())),
                        new GroupSettings("local", List.of(user.subject()))), null, null));
        realm = new Realm("corp", null, null, null, realm.users(), List.of(local));
        var replica = identities("admission.allow-all=false", "admission.allowed-groups=ops");
        var access = admission(replica, NOW);
        assertThrows(ProviderAdmission.Denied.class, () -> access.check(user));
        var evidence = access.check(replica.resolve("corp", ISSUER, "one", Map.of("groups", List.of("ops"))));
        var service = new GroupService(Duration.ofMinutes(5), 100, Ticker.systemTicker(), NOW, access);
        assertEquals(Set.of("ops", "local"), service.groups(realm, user.subject(), evidence.version()));
    }

    @Test void onlyCompleteProviderMembershipCanAdmit() {
        var ids = identities("admission.allow-all=false", "admission.allowed-groups=ops", "claim-ttl=30s");
        var access = admission(ids, NOW);
        for (Map<String, ?> claims : List.of(Map.<String,Object>of(), Map.of("groups", List.of("dev")),
                Map.of("groups", List.of("ops", "System:authenticated")), Map.of("groups", List.of("ops"), "hasgroups", true),
                Map.of("groups", List.of("ops"), "_claim_names", Map.of("groups", "src")))) {
            assertThrows(ProviderAdmission.Denied.class, () ->
                    access.check(ids.resolve("corp", ISSUER, "one", Map.copyOf(claims))));
        }
        assertEquals(NOW.instant().plusSeconds(30), access.check(ids.resolve("corp", ISSUER, "one",
                Map.of("groups", List.of("ops")))).validUntil());
    }
}
