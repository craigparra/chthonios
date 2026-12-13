package org.chthonios.iam.realm.user;

import com.github.benmanes.caffeine.cache.Ticker;
import org.chthonios.iam.realm.PasswordForToken;
import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.access.Grant;
import org.chthonios.iam.realm.access.RealmClient;
import org.chthonios.iam.realm.access.RealmStore;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GroupServiceTest {

    private final AtomicLong nanos = new AtomicLong();
    private final Ticker ticker = nanos::get;
    private final CountingSource source = new CountingSource();
    private final GroupService service = new GroupService(Duration.ofMinutes(5), 1000, ticker);

    @Test
    void addsFileAndDbGroupsToTheSourcesOwn() {
        source.groups = Set.of("staff");
        Realm realm = realm("r", source, store("ops"), store("db-admins"));

        assertEquals(Set.of("staff", "ops", "db-admins"), service.groups(realm, "bob"));
    }

    @Test
    void asksTheSourceOnceWithinTheCacheTime() {
        Realm realm = realm("r", source);

        service.groups(realm, "BOB");
        service.groups(realm, "bob");
        assertEquals(1, source.calls.get());

        nanos.addAndGet(Duration.ofMinutes(5).plusSeconds(1).toNanos());
        service.groups(realm, "bob");
        assertEquals(2, source.calls.get());
    }

    @Test
    void realmsDoNotShareAnswers() {
        service.groups(realm("a", source), "bob");
        service.groups(realm("b", source), "bob");
        assertEquals(2, source.calls.get());
    }

    @Test
    void aFailedLookupIsRefusedAndNotRemembered() {
        Realm realm = realm("r", source);
        source.fail = true;

        assertThrows(SourceUnavailableException.class, () -> service.groups(realm, "bob"));
        source.fail = false;
        source.groups = Set.of("staff");

        assertEquals(Set.of("staff"), service.groups(realm, "bob"));
        assertEquals(2, source.calls.get());
    }

    @Test
    void aStoreThatFailsIsRefusedToo() {
        RealmStore broken = new StubStore(Set.of()) {
            @Override
            public Set<String> groupsListing(String username) {
                throw new IllegalStateException("db down");
            }
        };
        assertThrows(SourceUnavailableException.class, () -> service.groups(realm("r", source, broken), "bob"));
    }

    @Test
    void theAnswerCannotBeChanged() {
        source.groups = Set.of("staff");
        Set<String> groups = service.groups(realm("r", source), "bob");
        assertThrows(UnsupportedOperationException.class, () -> groups.add("root"));
    }

    @Test
    void forgetMakesTheNextCallAskAgain() {
        Realm realm = realm("r", source);
        service.groups(realm, "bob");
        service.forget(realm);
        service.groups(realm, "bob");
        assertEquals(2, source.calls.get());
    }

    @Test
    void forgetLeavesOtherRealmsAlone() {
        Realm a = realm("a", source);
        Realm b = realm("b", source);
        service.groups(a, "bob");
        service.groups(b, "bob");
        service.forget(a);
        service.groups(b, "bob");
        assertEquals(2, source.calls.get());
    }

    @Test
    void forgetDefeatsALookupAlreadyInFlight() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        source.groups = Set.of("old");
        source.started = started;
        source.release = release;
        Realm realm = realm("r", source);

        CompletableFuture<Set<String>> inFlight = CompletableFuture.supplyAsync(() -> service.groups(realm, "bob"));
        assertTrue(started.await(5, TimeUnit.SECONDS));
        service.forget(realm);
        source.groups = Set.of("new");
        source.release = null;
        release.countDown();
        assertEquals(Set.of("old"), inFlight.get(5, TimeUnit.SECONDS));

        assertEquals(Set.of("new"), service.groups(realm, "bob"));
        assertEquals(2, source.calls.get());
    }

    @Test
    void theCacheIsBoundedByTheGroupNamesItHolds() {
        GroupService small = new GroupService(Duration.ofMinutes(5), 10, ticker);
        Set<String> many = new HashSet<>();
        for (int i = 0; i < 8; i++) {
            many.add("g" + i);
        }
        source.groups = many;
        Realm realm = realm("r", source);

        small.groups(realm, "a");
        small.groups(realm, "b");
        small.groups(realm, "b");
        small.groups(realm, "a");
        assertEquals(4, source.calls.get(), "two users of 8 groups cannot both fit in 10");
        assertFalse(small.groups(realm, "a").isEmpty());
    }

    @Test
    void concurrentCallersOfAFailingSourceShareOneLookupAndAllFail() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        source.fail = true;
        source.started = started;
        source.release = release;
        Realm realm = realm("r", source);

        List<CompletableFuture<Object>> callers = new ArrayList<>();
        callers.add(attempt(realm, "bob"));
        assertTrue(started.await(5, TimeUnit.SECONDS));
        for (int i = 0; i < 4; i++) {
            callers.add(attempt(realm, "bob"));
        }
        Thread.sleep(300);
        release.countDown();

        Set<Throwable> seen = new HashSet<>();
        for (CompletableFuture<Object> caller : callers) {
            Object result = caller.get(5, TimeUnit.SECONDS);
            assertTrue(result instanceof SourceUnavailableException, String.valueOf(result));
            seen.add((Throwable) result);
        }
        assertEquals(1, source.calls.get());
        assertEquals(5, seen.size(), "each caller gets its own exception");
    }

    @Test
    void concurrentCallersOfASlowSourceShareOneLookupAndTheAnswer() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        source.groups = Set.of("staff");
        source.started = started;
        source.release = release;
        Realm realm = realm("r", source);

        List<CompletableFuture<Object>> callers = new ArrayList<>();
        callers.add(attempt(realm, "bob"));
        assertTrue(started.await(5, TimeUnit.SECONDS));
        for (int i = 0; i < 4; i++) {
            callers.add(attempt(realm, "bob"));
        }
        Thread.sleep(300);
        release.countDown();

        for (CompletableFuture<Object> caller : callers) {
            assertEquals(Set.of("staff"), caller.get(5, TimeUnit.SECONDS));
        }
        assertEquals(1, source.calls.get());
    }

    @Test
    void aCallAfterASharedFailureAsksAgain() {
        Realm realm = realm("r", source);
        source.fail = true;
        assertThrows(SourceUnavailableException.class, () -> service.groups(realm, "bob"));
        assertThrows(SourceUnavailableException.class, () -> service.groups(realm, "bob"));
        assertEquals(2, source.calls.get());
    }

    @Test
    void aSlowLookupForOneUserDoesNotBlockAnotherUser() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        source.blockUser = "bob";
        source.started = started;
        source.release = release;
        Realm realm = realm("r", source);

        CompletableFuture<Object> slow = attempt(realm, "bob");
        assertTrue(started.await(5, TimeUnit.SECONDS));
        CompletableFuture<Object> other = attempt(realm, "alice");
        assertEquals(Set.of(), other.get(2, TimeUnit.SECONDS));
        release.countDown();
        slow.get(5, TimeUnit.SECONDS);
    }

    @Test
    void neverReturnsSystemAuthenticatedEvenWhenASourceOrStoreHoldsAGroupOfThatName() {
        source.groups = Set.of("system:authenticated", "staff");
        Realm realm = realm("r", source, store("system:authenticated", "ops"));

        assertEquals(Set.of("staff", "ops"), service.groups(realm, "bob"));
    }

    private CompletableFuture<Object> attempt(Realm realm, String user) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return service.groups(realm, user);
            } catch (RuntimeException e) {
                return e;
            }
        });
    }

    private static Realm realm(String name, UserSource source, RealmStore... stores) {
        return new Realm(name, "https://iam.test/realms/" + name, "RS256", PasswordForToken.EVERYONE,
                new UserChain(List.of(source)), List.of(stores));
    }

    private static RealmStore store(String... groups) {
        return new StubStore(Set.of(groups));
    }

    private static class StubStore implements RealmStore {
        private final Set<String> groups;

        StubStore(Set<String> groups) {
            this.groups = groups;
        }

        @Override
        public Set<String> groupsListing(String username) {
            return groups;
        }

        @Override
        public List<Grant> grants(String username, Set<String> groups) {
            return List.of();
        }

        @Override
        public Optional<RealmClient> client(String clientId) {
            return Optional.empty();
        }
    }

    private static class CountingSource implements UserSource {
        final AtomicInteger calls = new AtomicInteger();
        volatile Set<String> groups = Set.of();
        volatile boolean fail;
        volatile CountDownLatch started;
        volatile CountDownLatch release;
        volatile String blockUser;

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
            calls.incrementAndGet();
            Set<String> answer = groups;
            boolean gated = blockUser == null || blockUser.equals(user.username());
            if (started != null && gated) {
                started.countDown();
            }
            CountDownLatch gate = gated ? release : null;
            if (gate != null) {
                try {
                    gate.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            if (fail) {
                throw new SourceUnavailableException("down");
            }
            return answer;
        }
    }
}
