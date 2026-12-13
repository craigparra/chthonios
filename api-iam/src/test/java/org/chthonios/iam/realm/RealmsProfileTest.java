package org.chthonios.iam.realm;

import org.chthonios.iam.conf.SwitchableSource;
import org.chthonios.iam.realm.access.Grant;
import org.chthonios.iam.realm.user.SourceUnavailableException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Set;

import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.junit.jupiter.api.Assertions.assertEquals;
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
    @Value("${chthonios.service.iam.audience}")
    private String iamAudience;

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
    void thePartnersAndFlakyRealmsKeepTheirOwnUsers() {
        Realm partners = realms.find("partners").orElseThrow();
        assertTrue(partners.users().authenticate("bob", List.of("partnerpass")).isPresent());
        assertTrue(realms.find("default").orElseThrow().users().find("bob").isEmpty());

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
}
