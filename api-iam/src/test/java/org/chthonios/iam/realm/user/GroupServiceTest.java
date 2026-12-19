package org.chthonios.iam.realm.user;

import com.github.benmanes.caffeine.cache.Ticker;
import org.chthonios.iam.realm.PasswordForToken;
import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.ShippedGrants;
import org.chthonios.iam.realm.access.AccessService;
import org.chthonios.iam.realm.access.Grant;
import org.chthonios.iam.realm.access.TargetPolicy;
import org.chthonios.iam.realm.access.RealmClient;
import org.chthonios.iam.realm.access.RealmStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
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

    private final List<Thread> threads = new ArrayList<>();
    private final AtomicLong nanos = new AtomicLong();
    private final Ticker ticker = nanos::get;
    private final CountingSource source = new CountingSource();
    private final GroupService service = new GroupService(Duration.ofMinutes(5), 1000, ticker);

    @Test
    void aVersionBelongsOnlyToItsRealmAndUserAndExpiresEvenOnCacheHits() {
        Realm realm = realm("r", source, new StubStore(Set.of()) {
            @Override
            public List<Grant> grants(String username, Set<String> groups) {
                return groups.contains("Ops") ? List.of(new Grant(null, "Ops", "iac", Set.of("iac:write")))
                        : List.of(new Grant(null, "Billing", "iac", Set.of("iac:read")));
            }
        });
        source.groups = Set.of("Ops");
        var clock = new Clock() {
            Instant now = Instant.EPOCH;
            @Override public Instant instant() { return now; }
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
        };
        var deadline = clock.instant().plusSeconds(120);
        var evidence = new MembershipEvidence("entra", "version-a", deadline);
        var resolved = new MembershipEvidence.Resolved("r", "alice", evidence, () -> Set.of("Billing"));
        var another = new MembershipEvidence.Resolved("r", "alice",
                new MembershipEvidence("entra", "version-b", deadline.plusSeconds(60)), () -> Set.of("Engineering"));
        var linked = new GroupService(Duration.ofMinutes(5), 1000, ticker, clock,
                id -> "version-b".equals(id) ? another : resolved);
        var access = new AccessService(linked, new TargetPolicy(new ShippedGrants("iam", "iac", "user"), Set.of()));
        assertEquals(Set.of("Ops"), linked.groups(realm, "alice"));
        assertEquals(Set.of("Billing"), linked.groups(realm, "ALICE", "version-a"));
        assertEquals(Set.of("Engineering"), linked.groups(realm, "alice", "version-b"));
        assertEquals(Set.of("Billing"), linked.groups(realm, "alice", "version-a"));
        assertEquals(Set.of("Ops"), linked.groups(realm, "alice"));
        assertEquals(Set.of("iac:write"), access.forUser(realm, "alice", Set.of(), Set.of("iac")).scopes());
        assertEquals(Set.of("iac:read"), access.forUser(realm, "alice", Set.of(), Set.of("iac"), "version-a").scopes());
        assertThrows(SourceUnavailableException.class, () -> linked.groups(realm, "bob", "version-a"));
        assertThrows(SourceUnavailableException.class, () -> linked.groups(realm("other", source), "alice", "version-a"));
        assertThrows(SourceUnavailableException.class, () -> linked.groups(realm, "alice", "other"));
        clock.now = deadline;
        assertEquals(Set.of("Engineering"), linked.groups(realm, "alice", "version-b"));
        assertThrows(SourceUnavailableException.class, () -> linked.groups(realm, "alice", "version-a"));
    }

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

        List<Caller> callers = new ArrayList<>();
        callers.add(call(realm, "bob"));
        assertTrue(started.await(5, TimeUnit.SECONDS));
        for (int i = 0; i < 4; i++) {
            callers.add(call(realm, "bob"));
        }
        awaitSharing(callers.subList(1, callers.size()));
        release.countDown();

        Set<Throwable> seen = new HashSet<>();
        for (Caller caller : callers) {
            Object result = caller.result.get(5, TimeUnit.SECONDS);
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

        List<Caller> callers = new ArrayList<>();
        callers.add(call(realm, "bob"));
        assertTrue(started.await(5, TimeUnit.SECONDS));
        for (int i = 0; i < 4; i++) {
            callers.add(call(realm, "bob"));
        }
        awaitSharing(callers.subList(1, callers.size()));
        release.countDown();

        for (Caller caller : callers) {
            assertEquals(Set.of("staff"), caller.result.get(5, TimeUnit.SECONDS));
        }
        assertEquals(1, source.calls.get());
    }

    @Test
    void aCallerAfterForgetDoesItsOwnLookupInsteadOfWaitingForTheOldOne() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        source.groups = Set.of("old");
        source.started = started;
        source.release = release;
        Realm realm = realm("r", source);

        Caller old = call(realm, "bob");
        assertTrue(started.await(5, TimeUnit.SECONDS));
        service.forget(realm);
        source.groups = Set.of("new");
        source.release = null;

        assertEquals(Set.of("new"), call(realm, "bob").result.get(5, TimeUnit.SECONDS));
        assertFalse(old.result.isDone(), "the old lookup is still running");
        assertEquals(2, source.calls.get());
        release.countDown();
        assertEquals(Set.of("old"), old.result.get(5, TimeUnit.SECONDS));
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

        Caller slow = call(realm, "bob");
        assertTrue(started.await(5, TimeUnit.SECONDS));
        assertEquals(Set.of(), call(realm, "alice").result.get(5, TimeUnit.SECONDS));
        release.countDown();
        slow.result.get(5, TimeUnit.SECONDS);
    }

    @Test
    void neverReturnsSystemAuthenticatedEvenWhenASourceOrStoreHoldsAGroupOfThatName() {
        source.groups = Set.of("system:authenticated", "staff");
        Realm realm = realm("r", source, store("system:authenticated", "ops"));

        assertEquals(Set.of("staff", "ops"), service.groups(realm, "bob"));
    }

    private record Caller(Thread thread, CompletableFuture<Object> result) {
    }

    // Each caller gets a thread of its own, so the result does not depend on how many CPUs the machine has.
    private Caller call(Realm realm, String user) {
        CompletableFuture<Object> result = new CompletableFuture<>();
        Thread thread = new Thread(() -> {
            try {
                result.complete(service.groups(realm, user));
            } catch (Throwable e) {
                result.complete(e);
            }
        }, "group-caller-" + user);
        thread.setDaemon(true);
        threads.add(thread);
        thread.start();
        return new Caller(thread, result);
    }

    private static void awaitSharing(List<Caller> waiters) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!waiters.stream().allMatch(GroupServiceTest::isWaitingOnSharedLookup)) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("callers never joined the shared lookup: "
                        + waiters.stream().filter(c -> !isWaitingOnSharedLookup(c)).count() + " of "
                        + waiters.size() + " were not waiting for it");
            }
            Thread.sleep(5);
        }
    }

    private static boolean isWaitingOnSharedLookup(Caller caller) {
        for (StackTraceElement frame : caller.thread().getStackTrace()) {
            if (frame.getClassName().equals(GroupService.class.getName()) && frame.getMethodName().equals("await")) {
                return true;
            }
        }
        return false;
    }

    @AfterEach
    void stopCallers() throws InterruptedException {
        for (Thread thread : threads) {
            thread.interrupt();
            thread.join(5000);
            assertFalse(thread.isAlive(), "a caller thread is still running");
        }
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
            // Read before the test is told, because it may then take the gate away for later calls.
            CountDownLatch gate = gated ? release : null;
            if (started != null && gated) {
                started.countDown();
            }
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
