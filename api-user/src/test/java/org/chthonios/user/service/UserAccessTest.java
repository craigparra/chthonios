package org.chthonios.user.service;

import org.chthonios.core.lang.InvalidCredentialException;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.user.conf.UserSettings;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.chthonios.user.service.UserAccess.Operation.*;
import static org.junit.jupiter.api.Assertions.*;

class UserAccessTest {
    private static final String AUDIENCE = "https://service-user-v1.dev.chthonios.org";
    private final UserAccess access = new UserAccess(new UserSettings(Map.of(
            "default", new UserSettings.Realm(List.of()), "partner", new UserSettings.Realm(List.of())),
            Map.of(), AUDIENCE));

    private static AuthenticationDetails caller(String realm, String subject, List<String> audience, long expires,
                                                String... scopes) {
        return new AuthenticationDetails(realm, subject, audience, List.of(scopes), null, List.of(), expires);
    }

    private static AuthenticationDetails caller(String realm, String subject, String... scopes) {
        return caller(realm, subject, List.of(AUDIENCE), System.currentTimeMillis() + 60_000, scopes);
    }

    @Test void confinesToCallerRealm() throws Exception {
        var noScope = caller("default", "alice");
        var partner = caller("partner", "carol", "user:self", "user:directory", "user:profile");
        assertThrows(UnauthorisedAccessException.class, () -> access.require(noScope, DIRECTORY, null));
        assertEquals("partner", access.require(partner, PROFILE, "alice"));
        assertEquals("partner", access.require(partner, DIRECTORY, null));
        assertEquals("partner", access.require(partner, SELF, null));

        // Each operation needs its own scope and no other scope stands in for it.
        var scopes = Map.of(SELF, "user:self", DIRECTORY, "user:directory", PROFILE, "user:profile",
                LINKS_ADMIN, "user:links:admin", RESOLVE, "user:resolve");
        for (var operation : UserAccess.Operation.values()) {
            // Resolve is for service clients, so its holder is one.
            String holder = operation == RESOLVE ? "client:notifier" : "alice";
            var granted = caller("default", holder, scopes.get(operation));
            assertEquals("default", access.require(granted, operation, "bob"), operation.name());
            for (var other : UserAccess.Operation.values()) {
                if (other == operation) continue;
                var denied = caller("default", holder, scopes.get(other));
                assertThrows(UnauthorisedAccessException.class, () -> access.require(denied, operation, "bob"),
                        operation + " with " + other);
            }
        }

        // A mixed or missing audience, or an unconfigured realm, is refused before any scope counts.
        var all = new String[]{"user:self", "user:directory", "user:profile", "user:links:admin", "user:resolve"};
        var future = System.currentTimeMillis() + 60_000;
        assertThrows(UnauthorisedAccessException.class, () -> access.require(
                caller("default", "alice", List.of(AUDIENCE, "https://other"), future, all), DIRECTORY, null));
        assertThrows(UnauthorisedAccessException.class, () -> access.require(
                caller("default", "alice", List.of("https://other"), future, all), DIRECTORY, null));
        assertThrows(UnauthorisedAccessException.class, () -> access.require(
                caller("elsewhere", "alice", all), DIRECTORY, null));

        // Expired tokens and expired sign-in evidence are invalid credentials.
        assertThrows(InvalidCredentialException.class, () -> access.require(
                caller("default", "alice", List.of(AUDIENCE), System.currentTimeMillis() - 1, all), SELF, null));
        var evidence = new AuthenticationDetails("default", "alice", List.of(AUDIENCE), List.of(all), null, List.of(),
                future, "evidence", System.currentTimeMillis() / 1000 - 1);
        assertThrows(InvalidCredentialException.class, () -> access.require(evidence, SELF, null));
        assertThrows(InvalidCredentialException.class, () -> access.require(null, SELF, null));
        assertThrows(InvalidCredentialException.class, () -> access.require(caller("default", " ", all), SELF, null));

        // Only a person has a profile of their own. A client holding every scope still cannot ask for /user/me.
        assertThrows(UnauthorisedAccessException.class, () -> access.require(
                caller("default", "client:reporter", all), SELF, null));
        assertEquals("default", access.require(caller("default", "client:reporter", all), DIRECTORY, null));

        // A profile and a link change name their subject. A client may administer links.
        assertThrows(IllegalArgumentException.class, () -> access.require(partner, PROFILE, null));
        assertThrows(IllegalArgumentException.class, () -> access.require(partner, PROFILE, " "));
        var admin = caller("partner", "client:linker", "user:links:admin");
        assertEquals("partner", access.require(admin, LINKS_ADMIN, "carol"));
        assertThrows(IllegalArgumentException.class, () -> access.require(admin, LINKS_ADMIN, null));
        assertThrows(IllegalArgumentException.class, () -> access.require(admin, LINKS_ADMIN, " "));
        assertThrows(IllegalArgumentException.class, () -> access.require(partner, null, null));
    }

    @Test void resolveIsForServiceClients() throws Exception {
        // A client with the scope resolves, in its own realm.
        assertEquals("partner", access.require(caller("partner", "client:notifier", "user:resolve"), RESOLVE, null));
        // A person holding the scope, or a client without it, is refused.
        assertThrows(UnauthorisedAccessException.class, () -> access.require(
                caller("default", "alice", "user:resolve"), RESOLVE, null));
        assertThrows(UnauthorisedAccessException.class, () -> access.require(
                caller("default", "client:notifier", "user:directory", "user:profile"), RESOLVE, null));
        // Only a well-formed client subject counts: a prefix with no id, other prefixes and padding do not.
        for (String subject : List.of("client:", "client: ", "client", "system:authenticated", "Client:x", " client:x",
                "client:x ", "client:a\nb", "xclient:x")) {
            assertThrows(UnauthorisedAccessException.class, () -> access.require(
                    caller("default", subject, "user:resolve"), RESOLVE, null), subject);
        }
        // Expired or foreign-audience clients stay refused before the scope counts.
        assertThrows(InvalidCredentialException.class, () -> access.require(caller("default", "client:notifier",
                List.of(AUDIENCE), System.currentTimeMillis() - 1, "user:resolve"), RESOLVE, null));
        assertThrows(UnauthorisedAccessException.class, () -> access.require(caller("default", "client:notifier",
                List.of("https://other"), System.currentTimeMillis() + 60_000, "user:resolve"), RESOLVE, null));
    }
}
