package org.chthonios.notify.service;

import org.chthonios.core.lang.InvalidCredentialException;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.notify.conf.NotifySettings;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.chthonios.notify.service.NotifyAccess.Operation.*;
import static org.junit.jupiter.api.Assertions.*;

class NotifyAccessTest {
    private static final String AUDIENCE = "https://service-user-v1.dev.chthonios.org";
    private final NotifyAccess access = new NotifyAccess(new NotifySettings(Map.of(
            "default", new NotifySettings.Realm(Map.of()), "partner", new NotifySettings.Realm(Map.of()))), AUDIENCE);

    private static AuthenticationDetails caller(String realm, String subject, List<String> audience, long expires,
                                                String... scopes) {
        return new AuthenticationDetails(realm, subject, audience, List.of(scopes), null, List.of(), expires);
    }

    private static AuthenticationDetails caller(String realm, String subject, String... scopes) {
        return caller(realm, subject, List.of(AUDIENCE), System.currentTimeMillis() + 60_000, scopes);
    }

    @Test void notifyNeedsItsScope() throws Exception {
        assertEquals("default", access.require(caller("default", "client:deployer", "user:notify"), SEND));
        assertEquals("partner", access.require(caller("partner", "client:deployer", "user:notify"), SEND));
        // A person may hold the scope as well; the realm is always the caller's.
        assertEquals("default", access.require(caller("default", "alice", "user:notify"), SEND));
        assertThrows(UnauthorisedAccessException.class, () -> access.require(caller("default", "client:quiet"), SEND));
        assertThrows(UnauthorisedAccessException.class, () -> access.require(
                caller("default", "client:quiet", "user:resolve", "user:directory"), SEND));
        // The admin scope does not stand in for the send scope, nor the send scope for the admin one.
        assertThrows(UnauthorisedAccessException.class, () -> access.require(
                caller("default", "alice", "user:notify:admin"), SEND));
        assertThrows(UnauthorisedAccessException.class, () -> access.require(
                caller("default", "client:deployer", "user:notify"), ADMIN));
    }

    @Test void adminsActInTheirOwnRealm() throws Exception {
        assertEquals("partner", access.require(caller("partner", "carol", "user:notify:admin"), ADMIN));
        assertEquals("default", access.require(caller("default", "client:types", "user:notify:admin"), ADMIN));
        // An unconfigured realm is refused whatever the token holds.
        assertThrows(UnauthorisedAccessException.class, () -> access.require(
                caller("elsewhere", "dave", "user:notify:admin", "user:notify"), ADMIN));
        assertThrows(UnauthorisedAccessException.class, () -> access.require(
                caller("elsewhere", "client:deployer", "user:notify"), SEND));
    }

    @Test void refusesBadCredentialsBeforeScopes() {
        var all = new String[]{"user:notify", "user:notify:admin"};
        long future = System.currentTimeMillis() + 60_000;
        // A mixed or foreign audience is refused even with every scope.
        assertThrows(UnauthorisedAccessException.class, () -> access.require(
                caller("default", "alice", List.of(AUDIENCE, "https://other"), future, all), SEND));
        assertThrows(UnauthorisedAccessException.class, () -> access.require(
                caller("default", "alice", List.of("https://other"), future, all), ADMIN));
        assertThrows(UnauthorisedAccessException.class, () -> access.require(
                caller("default", "alice", List.of(), future, all), SEND));
        // Expired tokens, expired sign-in evidence, no caller and a blank subject are invalid credentials.
        assertThrows(InvalidCredentialException.class, () -> access.require(
                caller("default", "alice", List.of(AUDIENCE), System.currentTimeMillis() - 1, all), SEND));
        var evidence = new AuthenticationDetails("default", "alice", List.of(AUDIENCE), List.of(all), null, List.of(),
                future, "evidence", System.currentTimeMillis() / 1000 - 1);
        assertThrows(InvalidCredentialException.class, () -> access.require(evidence, ADMIN));
        assertThrows(InvalidCredentialException.class, () -> access.require(null, SEND));
        assertThrows(InvalidCredentialException.class, () -> access.require(caller("default", " ", all), SEND));
        assertThrows(IllegalArgumentException.class, () -> access.require(caller("default", "alice", all), null));
    }

    @Test void audienceIsConfigurable() throws Exception {
        var own = new NotifyAccess(new NotifySettings(Map.of("default", new NotifySettings.Realm(Map.of()))),
                "https://service-notify-v1.dev.chthonios.org");
        assertThrows(UnauthorisedAccessException.class, () -> own.require(
                caller("default", "client:deployer", "user:notify"), SEND));
        assertEquals("default", own.require(caller("default", "client:deployer",
                List.of("https://service-notify-v1.dev.chthonios.org"), System.currentTimeMillis() + 60_000,
                "user:notify"), SEND));
        assertThrows(IllegalArgumentException.class, () -> new NotifyAccess(new NotifySettings(Map.of()), " "));
    }
}
