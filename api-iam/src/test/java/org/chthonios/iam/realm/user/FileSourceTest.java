package org.chthonios.iam.realm.user;

import org.chthonios.iam.realm.RealmProperties.ClientSettings;
import org.chthonios.iam.realm.RealmProperties.GrantSettings;
import org.chthonios.iam.realm.RealmProperties.GroupSettings;
import org.chthonios.iam.realm.RealmProperties.RealmSettings;
import org.chthonios.iam.realm.RealmProperties.UserSettings;
import org.chthonios.iam.realm.access.Grant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FileSourceTest {

    private static final String PREFIX = "chthonios.service.iam.realms.default";
    private final PasswordEncoder encoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();
    private FileSource source;

    @BeforeEach
    void setUp() {
        source = new FileSource(PREFIX, new RealmSettings(null, null, null,
                List.of(new UserSettings("filebob", encoder.encode("filepass"), false, "File Bob", "bob@example.org"),
                        new UserSettings("svc-file", encoder.encode("50%+off"), true, null, null)),
                List.of(new GroupSettings("file-admins", List.of("bob")),
                        new GroupSettings("other", List.of("filebob"))),
                List.of(new GrantSettings(null, "file-admins", "aud", Set.of("a:b")),
                        new GrantSettings("Filebob", null, "aud", Set.of("c:d"))),
                List.of(new ClientSettings("iac", encoder.encode("iac-secret"), Set.of("aud"), Set.of("iam:groups"), true))));
    }

    @Test
    void ignoresTheCaseOfAUsernameAndKeepsTheConfiguredSpelling() {
        assertEquals("filebob", source.find("FileBob").orElseThrow().username());
        assertEquals("file", source.find("filebob").orElseThrow().source());
        assertTrue(source.find("nobody").isEmpty());
    }

    @Test
    void aFileGroupCanListAUserFromAnotherSource() {
        assertEquals(Set.of("file-admins"), source.groupsListing("BOB"));
        assertEquals(Set.of("other"), source.groupsListing("filebob"));
        assertTrue(source.groupsListing("nobody").isEmpty());
    }

    @Test
    void checksPasswordsAgainstTheStoredHashes() {
        RealmUser bob = source.find("filebob").orElseThrow();
        assertTrue(source.passwordMatches(bob, "filepass"));
        assertFalse(source.passwordMatches(bob, "wrong"));
        RealmUser svc = source.find("svc-file").orElseThrow();
        assertTrue(svc.serviceAccount());
        assertTrue(source.passwordMatches(svc, "50%+off"));
    }

    @Test
    void grantsComeFromTheUserOrFromAnyOfTheirGroups() {
        List<Grant> grants = source.grants("filebob", Set.of("file-admins"));
        assertEquals(2, grants.size());
        assertEquals(1, source.grants("someone", Set.of("file-admins")).size());
        assertTrue(source.grants("someone", Set.of()).isEmpty());
    }

    @Test
    void findsClientsByExactId() {
        assertTrue(source.client("iac").orElseThrow().actsForUsers());
        assertTrue(source.client("IAC").isEmpty());
    }

    @Test
    void aUserListedTwiceWithDifferentCapitalsIsADuplicate() {
        RealmSettings settings = new RealmSettings(null, null, null,
                List.of(new UserSettings("Bob", encoder.encode("pw"), false, null, null),
                        new UserSettings("bOB", encoder.encode("pw"), false, null, null)),
                null, null, null);

        IllegalStateException e = assertThrows(IllegalStateException.class, () -> new FileSource(PREFIX, settings));
        assertTrue(e.getMessage().contains(PREFIX + ".users[1].username"), e.getMessage());
    }
}
