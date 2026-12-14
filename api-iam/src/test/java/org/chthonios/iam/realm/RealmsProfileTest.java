package org.chthonios.iam.realm;

import org.chthonios.iam.conf.SwitchableSource;
import org.chthonios.iam.realm.access.Grant;
import org.chthonios.iam.realm.key.RealmKeys;
import org.chthonios.iam.realm.user.DbSourceFactory;
import org.chthonios.iam.realm.user.RealmUser;
import org.chthonios.iam.realm.user.SourceUnavailableException;
import org.chthonios.iam.realm.user.UserChain;
import org.chthonios.iam.realm.user.UserSourceFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Set;

import static org.chthonios.core.conf.Components.IAM_FLYWAY_MIGRATIONS;
import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAM;
import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Checks that the realms every later test relies on load, with passwords that match their hashes. */
@SpringBootTest
@ActiveProfiles({PROFILE_IN_MEMORY, "realms"})
@DirtiesContext
class RealmsProfileTest {

    @Autowired
    private Realms realms;
    @Autowired
    private SwitchableSource switchable;
    @Autowired
    @Qualifier(JDBC_TEMPLATE_IAM)
    private JdbcTemplate iamJdbc;
    @Autowired
    private ConfigurableApplicationContext context;
    @Value("${chthonios.service.iam.audience}")
    private String iamAudience;

    @Test
    void onlyDevelopmentProfilesMayOmitProviderAdmission() {
        String iam = "chthonios.service.iam.";
        String provider = iam + "realms.default.providers.example.";
        var runner = new ApplicationContextRunner().withUserConfiguration(RealmsConfiguration.class)
                .withBean(UserSourceFactory.class, () -> new DbSourceFactory(iamJdbc) {})
                .withPropertyValues(iam + "base-url=https://iam.example", iam + "realms.default.sources=db",
                        provider + "client-id=sample", provider + "issuer-uri=https://issuer.example",
                        provider + "groups-from=claim");
        for (String profile : List.of("standalone", "in-memory", "compose", "ide-to-compose")) {
            runner.withPropertyValues("spring.profiles.active=" + profile)
                    .run(app -> assertNull(app.getStartupFailure()));
        }
        runner.withPropertyValues("spring.profiles.active=standalone,production")
                .run(app -> assertTrue(app.getStartupFailure().toString().contains("admission")));
        runner.withInitializer(app -> app.getEnvironment().setDefaultProfiles("standalone"))
                .run(app -> assertNull(app.getStartupFailure()));
    }

    @Test
    void theDefaultRealmHasItsFileUsersGroupsClientsAndGrants() {
        Realm realm = realms.find("default").orElseThrow();
        assertEquals("http://localhost:8080/iam/realms/default", realm.issuer());
        assertEquals(PasswordForToken.EVERYONE, realm.passwordForToken());
        assertTrue(realm.users().authenticate("filebob", List.of("filepass")).isPresent());
        assertTrue(realm.users().authenticate("SVC-FILE", List.of("50%+off")).orElseThrow().serviceAccount());
        assertEquals(Set.of("file-admins"), realm.stores().getFirst().groupsListing("bob"));
        assertTrue(realm.stores().getFirst().client("iac").orElseThrow().actsForUsers());
        assertEquals(Set.of("iac:read"), realm.stores().getFirst().client("viewer").orElseThrow().scopes());
        List<Grant> admin = realm.stores().getFirst().grants("bob", Set.of("file-admins"));
        assertEquals(List.of(new Grant(null, "file-admins", iamAudience, Set.of("iam:admin"))), admin);
    }

    @Test
    void theDefaultRealmAlsoHasTheDirectorysUsersAndTheirGroups() {
        UserChain users = realms.find("default").orElseThrow().users();
        RealmUser bob = users.authenticate("BOB", List.of("bobspassword")).orElseThrow();
        assertEquals(new RealmUser("bob", "ldap", false, "Bob Hamilton", null), bob);
        assertTrue(users.authenticate("bob", List.of("wrong")).isEmpty());
        assertEquals(Set.of("DG-Developers", "DG-Admins", "DG-Users"), users.sourceGroups("bob"));
    }

    @Test
    void thePartnersAndFlakyRealmsKeepTheirOwnUsers() {
        Realm partners = realms.find("partners").orElseThrow();
        assertTrue(partners.users().authenticate("bob", List.of("partnerpass")).isPresent());
        assertTrue(partners.users().authenticate("bob", List.of("bobspassword")).isEmpty());
        assertTrue(realms.find("default").orElseThrow().users().authenticate("bob", List.of("partnerpass")).isEmpty());

        Realm flaky = realms.find("flaky").orElseThrow();
        assertTrue(flaky.users().authenticate("safe", List.of("safepass")).isPresent());
        assertTrue(flaky.users().authenticate("dora", List.of("dorapass")).isPresent());
        assertEquals(Set.of("DG-Users"), flaky.users().sourceGroups("dora"));
    }

    @Test
    void theSwitchableSourceFailsOnlyWhileSwitchedOff() {
        Realm flaky = realms.find("flaky").orElseThrow();
        switchable.available(false);
        try {
            assertTrue(flaky.users().authenticate("safe", List.of("safepass")).isPresent());
            assertThrows(SourceUnavailableException.class, () -> flaky.users().find("dora"));
        } finally {
            switchable.available(true);
        }
        assertTrue(flaky.users().find("dora").isPresent());
    }

    @Test
    void theDatabaseStoreOfEveryRealmReadsTheMigratedTables() {
        iamJdbc.update("insert into realm_group_members (realm, group_name, username_key) values "
                + "('partners','db-staff','pat')");
        assertEquals(Set.of("db-staff"), realms.find("partners").orElseThrow().stores().get(1).groupsListing("PAT"));
        assertTrue(realms.find("default").orElseThrow().stores().get(1).groupsListing("pat").isEmpty());
    }

    @Test
    void theDatabaseSourceIsNotBuiltBeforeTheMigrationHasRun() {
        String[] dependsOn = context.getBeanFactory().getBeanDefinition("dbSourceFactory").getDependsOn();
        assertArrayEquals(new String[]{IAM_FLYWAY_MIGRATIONS}, dependsOn);
    }

    @Test
    void theRealmKeysAreNotBuiltBeforeTheMigrationHasRun() {
        String[] names = context.getBeanNamesForType(RealmKeys.class);
        assertEquals(1, names.length);
        assertArrayEquals(new String[]{IAM_FLYWAY_MIGRATIONS},
                context.getBeanFactory().getBeanDefinition(names[0]).getDependsOn());
    }
}
