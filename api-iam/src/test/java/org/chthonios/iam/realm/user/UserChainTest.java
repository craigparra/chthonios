package org.chthonios.iam.realm.user;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UserChainTest {

    @Test
    void theFirstSourceThatKnowsTheUserDecides() {
        StubSource first = new StubSource("first").user("bob", "right");
        StubSource second = new StubSource("second").user("bob", "other");
        UserChain chain = new UserChain(List.of(first, second));

        assertEquals("first", chain.authenticate("bob", List.of("right")).orElseThrow().source());
        assertTrue(chain.authenticate("bob", List.of("other")).isEmpty());
        assertEquals(0, second.checks.size());
    }

    @Test
    void aWrongPasswordStopsTheChain() {
        StubSource first = new StubSource("first").user("bob", "right");
        StubSource second = new StubSource("second").user("bob", "wrong");
        UserChain chain = new UserChain(List.of(first, second));

        assertTrue(chain.authenticate("bob", List.of("wrong")).isEmpty());
        assertEquals(0, second.checks.size());
    }

    @Test
    void anUnavailableSourceIsAnErrorNotAnUnknownUser() {
        StubSource first = new StubSource("first");
        StubSource down = new StubSource("down");
        down.available = false;
        UserChain chain = new UserChain(List.of(first, down));

        assertThrows(SourceUnavailableException.class, () -> chain.find("bob"));
        assertThrows(SourceUnavailableException.class, () -> chain.authenticate("bob", List.of("pw")));
        assertThrows(SourceUnavailableException.class, () -> chain.sourceGroups("bob"));
    }

    @Test
    void aUserInAnEarlierSourceWorksWhenALaterOneIsDown() {
        StubSource first = new StubSource("first").user("bob", "pw");
        StubSource down = new StubSource("down");
        down.available = false;
        UserChain chain = new UserChain(List.of(first, down));

        assertEquals("first", chain.find("bob").orElseThrow().source());
        assertTrue(chain.authenticate("bob", List.of("pw")).isPresent());
        assertEquals(Set.of("first-group"), chain.sourceGroups("bob"));
    }

    @Test
    void aNameThatSeveralEntriesOfASourceHaveStopsTheChain() {
        StubSource duplicate = new StubSource("duplicate");
        duplicate.duplicated = true;
        StubSource later = new StubSource("later").user("bob", "pw");
        UserChain chain = new UserChain(List.of(duplicate, later));

        assertTrue(chain.find("bob").isEmpty());
        assertTrue(chain.authenticate("bob", List.of("pw")).isEmpty());
        assertTrue(chain.sourceGroups("bob").isEmpty());
        assertEquals(0, later.finds);

        UserChain earlierWins = new UserChain(List.of(new StubSource("file").user("bob", "pw"), duplicate));
        assertEquals("file", earlierWins.authenticate("bob", List.of("pw")).orElseThrow().source());
        assertEquals(Set.of("file-group"), earlierWins.sourceGroups("bob"));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = "  ")
    void aBlankPasswordNeverReachesASource(String password) {
        StubSource source = new StubSource("first").user("bob", "pw");
        UserChain chain = new UserChain(List.of(source));
        List<String> candidates = new ArrayList<>();
        candidates.add(password);

        assertTrue(chain.authenticate("bob", candidates).isEmpty());
        assertEquals(0, source.checks.size());
    }

    @Test
    void triesTheSecondCandidateOnlyIfTheFirstFails() {
        StubSource source = new StubSource("first").user("bob", "a");
        UserChain chain = new UserChain(List.of(source));

        assertTrue(chain.authenticate("bob", List.of("a")).isPresent());
        assertEquals(1, source.checks.size());

        source.checks.clear();
        assertTrue(chain.authenticate("bob", List.of("a", "b")).isPresent());
        assertEquals(1, source.checks.size());

        source.checks.clear();
        assertTrue(chain.authenticate("bob", List.of("x", "a")).isPresent());
        assertEquals(2, source.checks.size());
    }

    @Test
    void anUnknownUserHasNoGroupsAndNoCandidateIsChecked() {
        StubSource source = new StubSource("first");
        UserChain chain = new UserChain(List.of(source));

        assertTrue(chain.find("nobody").isEmpty());
        assertTrue(chain.authenticate("nobody", List.of("pw")).isEmpty());
        assertTrue(chain.sourceGroups("nobody").isEmpty());
        assertFalse(chain.authenticate(null, List.of("pw")).isPresent());
        assertEquals(0, source.checks.size());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  ", " bob", "bob ", "\tbob", "client:iac", "bo\tb", "bo\u0000b", "bob\n"})
    void aNameThatIsAmbiguousIsUnknownAndNoSourceIsAsked(String username) {
        StubSource source = new StubSource("first").user(username, "pw").user("bob", "pw");
        UserChain chain = new UserChain(List.of(source));

        assertTrue(chain.find(username).isEmpty());
        assertTrue(chain.authenticate(username, List.of("pw")).isEmpty());
        assertTrue(chain.sourceGroups(username).isEmpty());
        assertEquals(0, source.finds);
        assertEquals(0, source.checks.size());
    }

    @Test
    void aSourceThatReturnsANameWithAColonIsTreatedAsUnknown() {
        StubSource first = new StubSource("first").answerAs("client:iac");
        StubSource second = new StubSource("second").user("bob", "pw");
        UserChain chain = new UserChain(List.of(first, second));

        assertTrue(chain.find("bob").isPresent());
        assertEquals("second", chain.find("bob").orElseThrow().source());
        assertTrue(new UserChain(List.of(first)).authenticate("bob", List.of("pw")).isEmpty());
        assertEquals(0, first.checks.size());
    }

    @Test
    void onlyFileAndDbUsersThatSignInReachesAreListed() {
        StubSource file = new StubSource("file").user("Bob", "pw").user("ann", "pw").user("a:b", "pw");
        StubSource db = new StubSource("db").user("Bob", "pw").user("cat", "pw");
        List<RealmUser> listed = new UserChain(List.of(file, db)).listed();
        assertEquals(List.of("Bob", "ann", "cat"), listed.stream().map(RealmUser::username).sorted().toList());
        assertEquals("file", listed.stream().filter(u -> u.username().equals("Bob")).findFirst().orElseThrow()
                .source());
    }

    @Test
    void aUserAnEarlierSourceKnowsIsNotListed() {
        StubSource ldap = new StubSource("ldap").user("bob", "pw");
        StubSource db = new StubSource("db").user("bob", "pw").user("cat", "pw");
        UserChain chain = new UserChain(List.of(ldap, db));

        assertEquals(List.of("cat"), chain.listed().stream().map(RealmUser::username).toList());
        assertEquals(List.of(), new UserChain(List.of(ldap)).listed());
        // A later source is never asked, so it cannot hide anyone.
        assertEquals(List.of("bob", "cat"), new UserChain(List.of(db, ldap)).listed().stream()
                .map(RealmUser::username).toList());
        ldap.duplicated = true;
        assertEquals(List.of(), chain.listed());
    }

    @Test
    void anEarlierSourceThatIsDownFailsTheListing() {
        StubSource ldap = new StubSource("ldap");
        StubSource db = new StubSource("db").user("cat", "pw");
        UserChain chain = new UserChain(List.of(ldap, db));
        ldap.available = false;
        assertThrows(SourceUnavailableException.class, chain::listed);
        ldap.available = true;
        db.available = false;
        assertThrows(SourceUnavailableException.class, chain::listed);
    }

    /** Knows users by exact name and records every password it is asked to check. */
    private static final class StubSource implements UserSource {
        private final String name;
        private final Map<String, String> passwords = new java.util.HashMap<>();
        final List<String> checks = new ArrayList<>();
        boolean available = true;
        boolean duplicated;
        int finds;
        private String answerAs;

        StubSource(String name) {
            this.name = name;
        }

        StubSource user(String username, String password) {
            passwords.put(username, password);
            return this;
        }

        StubSource answerAs(String username) {
            answerAs = username;
            return this;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public Optional<RealmUser> find(String username) {
            finds++;
            if (!available) {
                throw new SourceUnavailableException(name + " is down");
            }
            if (duplicated) {
                throw new DuplicateUserException(name + " has several");
            }
            if (answerAs != null) {
                return Optional.of(new RealmUser(answerAs, name, false, null, null));
            }
            return passwords.containsKey(username)
                    ? Optional.of(new RealmUser(username, name, false, null, null))
                    : Optional.empty();
        }

        @Override
        public List<RealmUser> list() {
            if (!available) {
                throw new SourceUnavailableException(name + " is down");
            }
            if (name.equals("ldap")) {
                throw new UnsupportedOperationException();
            }
            return passwords.keySet().stream().sorted().map(u -> new RealmUser(u, name, false, null, null)).toList();
        }

        @Override
        public boolean passwordMatches(RealmUser user, String password) {
            checks.add(password);
            return password.equals(passwords.get(user.username()));
        }

        @Override
        public Set<String> groups(RealmUser user) {
            return Set.of(name + "-group");
        }
    }
}
