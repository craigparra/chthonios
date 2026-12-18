package org.chthonios.iam.realm.access;

import com.github.benmanes.caffeine.cache.Ticker;
import org.chthonios.iam.realm.PasswordForToken;
import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.ShippedGrants;
import org.chthonios.iam.realm.user.GroupService;
import org.chthonios.iam.realm.user.RealmUser;
import org.chthonios.iam.realm.user.UserChain;
import org.chthonios.iam.realm.user.UserSource;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AccessServiceTest {

    private static final String IAM = "IAM";
    private static final String IAC = "IAC";

    private final List<Grant> grants = new ArrayList<>(List.of(
            new Grant(null, "system:authenticated", IAM, Set.of("iam:tokens")),
            new Grant("bob", null, IAC, Set.of("iac:read", "iac:write")),
            new Grant("bob", null, "reports", Set.of())));
    private final AccessService service = new AccessService(new GroupService(Duration.ofMinutes(5), 1000,
            Ticker.systemTicker()), new TargetPolicy(new ShippedGrants(IAM, IAC, "user"), Set.of("compute")));

    @Test
    void aStoredScopeCannotIntroduceASecondScopeWhenSerialized() {
        grants.add(new Grant("bob", null, "reports", Set.of("reports:read iac:write")));
        assertInvalid("invalid_scope", () -> service.forUser(realm(), "bob", Set.of(), Set.of("reports")));
    }

    @Test
    void aStaleMachineRegistrationCannotSupplyAnIacScope() {
        RealmClient client = new RealmClient("app", "{noop}x", Set.of("retired"), Set.of("iac:write"), false);
        assertInvalid("invalid_scope", () -> service.forClient(client, Set.of(), Set.of()));
    }

    @Test
    void givesEverythingGrantedWhenNothingIsAskedFor() {
        Access access = service.forUser(realm(), "bob", Set.of(), Set.of());

        assertEquals(Set.of(IAM, IAC, "reports"), access.audiences());
        assertEquals(Set.of("iam:tokens", "iac:read", "iac:write"), access.scopes());
    }

    @Test
    void givesOnlyWhatWasAskedForAndGranted() {
        Access access = service.forUser(realm(), "bob", Set.of("iac:read", "iam:admin"), Set.of());

        assertEquals(Set.of(IAC), access.audiences());
        assertEquals(Set.of("iac:read"), access.scopes());
    }

    @Test
    void limitsToTheRequestedAudience() {
        Access access = service.forUser(realm(), "bob", Set.of(), Set.of("reports"));

        assertEquals(Set.of("reports"), access.audiences());
        assertEquals(Set.of(), access.scopes());
    }

    @Test
    void scopesBelongToTheirAudience() {
        Access access = service.forUser(realm(), "bob", Set.of("iac:write", "iam:tokens"), Set.of(IAC));

        assertEquals(Set.of(IAC), access.audiences());
        assertEquals(Set.of("iac:write"), access.scopes());
    }

    @Test
    void distinctIacAudiencesNeedSelection() {
        grants.add(new Grant("bob", null, "compute", Set.of("iac:read")));

        assertInvalid("invalid_target", () -> service.forUser(realm(), "bob", Set.of(), Set.of()));
        assertInvalid("invalid_target", () -> service.forUser(realm(), "bob", Set.of("iac:write"),
                Set.of(IAC, "compute")));
        assertEquals(new Access(Set.of("compute"), Set.of("iac:read")),
                service.forUser(realm(), "bob", Set.of(), Set.of("compute")));
    }

    @Test
    void keepsOnlyWhatIsStillGrantedForTheSameAudience() {
        Access left = service.stillGranted(realm(), "bob", Map.of(IAM, Set.of("iac:read"), IAC,
                Set.of("iac:read", "iac:delete"), "gone", Set.of("iac:write")), null).orElseThrow();

        assertEquals(Set.of(IAM, IAC), left.audiences());
        assertEquals(Set.of("iac:read"), left.scopes());
    }

    @Test
    void holdingNoScopesOrNoAudiencesIsNotAskingForEverything() {
        assertEquals(new Access(Set.of(IAC), Set.of()),
                service.stillGranted(realm(), "bob", Map.of(IAC, Set.of()), null).orElseThrow());
        assertEquals(Optional.empty(), service.stillGranted(realm(), "bob", Map.of(), null));
        assertEquals(Optional.empty(),
                service.stillGranted(realm(), "bob", Map.of("gone", Set.of("iac:read")), null));
    }

    @Test
    void aGroupLimitCutsTheGrantsOfOtherGroupsOnly() {
        grants.add(new Grant(null, "staff", "admin", Set.of("admin:all")));
        Map<String, Set<String>> held = Map.of("admin", Set.of("admin:all"));

        for (Set<String> limit : List.of(Set.<String>of(), Set.of("other"), Set.of("system:authenticated"))) {
            assertEquals(Optional.empty(), service.stillGranted(realm(), "bob", held, limit));
            assertEquals(3, service.granted(realm(), "bob", limit).size());
        }
        for (Set<String> limit : List.of(Set.of("staff"), Set.of("STAFF", "other"))) {
            assertEquals(new Access(Set.of("admin"), Set.of("admin:all")),
                    service.stillGranted(realm(), "bob", held, limit).orElseThrow());
        }
        assertEquals(4, service.granted(realm(), "bob", null).size());
    }

    @Test
    void anAudienceThatGivesNoAskedScopeIsRefused() {
        assertInvalid("invalid_scope", () -> service.forUser(realm(), "bob", Set.of("iac:read"), Set.of(IAM)));
    }

    @Test
    void refusesWhenNothingIsLeft() {
        assertInvalid("invalid_scope", () -> service.forUser(realm(), "bob", Set.of("iam:admin"), Set.of()));
        assertInvalid("invalid_target", () -> service.forUser(realm(), "bob", Set.of(), Set.of("x")));
    }

    @Test
    void nothingGrantedAtAllIsInvalidScope() {
        grants.clear();
        assertInvalid("invalid_scope", () -> service.forUser(realm(), "bob", Set.of(), Set.of()));
    }

    @Test
    void addsTogetherGrantsForTheUserAndTheirGroups() {
        grants.add(new Grant(null, "staff", IAC, Set.of("iac:admin")));

        Access access = service.forUser(realm(), "bob", Set.of(), Set.of(IAC));

        assertEquals(Set.of("iac:read", "iac:write", "iac:admin"), access.scopes());
        assertEquals(4, service.granted(realm(), "bob").size());
    }

    @Test
    void systemAuthenticatedIsNeverAGroup() {
        assertTrue(!new GroupService(Duration.ofMinutes(5), 10, Ticker.systemTicker())
                .groups(realm(), "bob").contains("system:authenticated"));
    }

    @Test
    void aClientCapsWhatAUserGetsThroughIt() {
        RealmClient client = new RealmClient("c", "{noop}x", Set.of(IAC, "reports"), Set.of("iac:read"),
                false);

        Access all = service.forUserThrough(realm(), "bob", client, Set.of(), Set.of());
        assertEquals(Set.of(IAC, "reports"), all.audiences());
        assertEquals(Set.of("iac:read"), all.scopes());

        assertInvalid("invalid_target", () -> service.forUserThrough(realm(), "bob", client, Set.of(), Set.of(IAM)));
        assertInvalid("invalid_scope", () -> service.forUserThrough(realm(), "bob", client, Set.of("iac:write"),
                Set.of()));
    }

    @Test
    void aClientWithNoAudiencesOrScopesAllowsNothing() {
        RealmClient none = new RealmClient("c", "{noop}x", Set.of(), Set.of(), false);
        assertInvalid("invalid_scope", () -> service.forUserThrough(realm(), "bob", none, Set.of(), Set.of()));

        RealmClient noScopes = new RealmClient("c", "{noop}x", Set.of(IAC), Set.of(), false);
        Access access = service.forUserThrough(realm(), "bob", noScopes, Set.of(), Set.of());
        assertEquals(Set.of(IAC), access.audiences());
        assertEquals(Set.of(), access.scopes());
    }

    @Test
    void aClientGetsItsOwnAudiencesAndScopes() {
        RealmClient client = new RealmClient("c", "{noop}x", Set.of(IAC, "reports"), Set.of("a", "b"), false);

        Access all = service.forClient(client, Set.of(), Set.of());
        assertEquals(Set.of(IAC, "reports"), all.audiences());
        assertEquals(Set.of("a", "b"), all.scopes());

        Access some = service.forClient(client, Set.of("a", "zzz"), Set.of("reports"));
        assertEquals(Set.of("reports"), some.audiences());
        assertEquals(Set.of("a"), some.scopes());

        assertInvalid("invalid_target", () -> service.forClient(client, Set.of(), Set.of("x")));
        assertInvalid("invalid_scope", () -> service.forClient(client, Set.of("zzz"), Set.of()));
        assertInvalid("invalid_scope", () -> service.forClient(
                new RealmClient("d", "{noop}x", Set.of(), Set.of("a"), false), Set.of(), Set.of()));
    }

    @Test
    void theResultCannotBeChanged() {
        Access access = service.forUser(realm(), "bob", Set.of(), Set.of());
        assertThrows(UnsupportedOperationException.class, () -> access.scopes().add("x"));
        assertThrows(UnsupportedOperationException.class, () -> access.audiences().add("x"));
    }

    private static void assertInvalid(String code, org.junit.jupiter.api.function.Executable call) {
        OAuth2AuthenticationException e = assertThrows(OAuth2AuthenticationException.class, call);
        assertEquals(code, e.getError().getErrorCode());
    }

    private Realm realm() {
        RealmStore store = new RealmStore() {
            @Override
            public Set<String> groupsListing(String username) {
                return Set.of("staff");
            }

            @Override
            public List<Grant> grants(String username, Set<String> groups) {
                return grants.stream().filter(g -> g.user() != null ? g.user().equals(username)
                        : groups.contains(g.group())).toList();
            }

            @Override
            public Optional<RealmClient> client(String clientId) {
                return Optional.empty();
            }
        };
        UserSource source = new UserSource() {
            @Override
            public String name() {
                return "stub";
            }

            @Override
            public Optional<RealmUser> find(String username) {
                return Optional.of(new RealmUser(username, "stub", false, null, null));
            }

            @Override
            public boolean passwordMatches(RealmUser user, String password) {
                return false;
            }

            @Override
            public Set<String> groups(RealmUser user) {
                return Set.of();
            }
        };
        return new Realm("r", "https://iam.test/realms/r", "RS256", PasswordForToken.EVERYONE,
                new UserChain(List.of(source)), List.of(store));
    }
}
