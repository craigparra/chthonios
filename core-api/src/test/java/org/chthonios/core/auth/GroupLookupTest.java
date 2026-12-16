package org.chthonios.core.auth;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.chthonios.core.lang.ServiceUnavailableException;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.core.sdk.Iam;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GroupLookupTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final AuthenticationDetails BOB = user("default", "Bob", null);
    private static final Set<String> ALL = Set.of("Ops", "Staff");
    private final AtomicLong nanos = new AtomicLong();
    private final StubIam iam = new StubIam();
    private final TrustedRealms realms = new TrustedRealms("https://iam.test", List.of("default", "partners"));
    private final ServiceToken tokens = new ServiceToken(iam, realms, "https://iam.test", "app", "secret", nanos::get);
    private final GroupLookup lookup = new GroupLookup(iam, tokens, nanos::get);

    private static AuthenticationDetails user(String realm, String name, List<String> limit) {
        return new AuthenticationDetails(realm, name, List.of("app"), List.of(), limit, List.of(), 0);
    }

    @Test
    void freshGroupsBypassesSharedCacheAndHonoursLimits() throws Exception {
        assertEquals(ALL, lookup.groups(BOB));
        iam.groups = List.of("Billing", "Ops");
        assertEquals(Set.of("Billing"), lookup.freshGroups(user("default", "Bob", List.of("billing"))));
        assertEquals(ALL, lookup.groups(BOB));
        iam.groupStatus = 503;
        assertThrows(ServiceUnavailableException.class, () -> lookup.freshGroups(BOB));
    }

    @Test
    void linkedUserNeverBorrowsAnotherSessionGroups() throws Exception {
        var lookup = new GroupLookup(iam, tokens, nanos::get, Clock.fixed(Instant.ofEpochSecond(10), ZoneOffset.UTC));
        var ldapAlice = user("default", "alice", null);
        var entraAlice = new AuthenticationDetails("default", "alice", List.of("app"), List.of(), null,
                List.of(), 1, "version-a", 2000000000L);
        iam.groups = List.of("Ops");
        assertEquals(Set.of("Ops"), lookup.groups(ldapAlice));
        iam.groups = List.of("Billing");
        assertEquals(Set.of("Billing"), lookup.groups(entraAlice));
        var replayedLdapEvent = JSON.readValue(JSON.writeValueAsString(ldapAlice), AuthenticationDetails.class);
        assertEquals(Set.of("Ops"), lookup.groups(replayedLdapEvent));
        assertEquals(2, iam.lookups.get());
        var limited = new AuthenticationDetails("default", "alice", List.of("app"), List.of(), List.of("Ops"),
                List.of(), 1, "version-a", 2000000000L);
        assertEquals(Set.of(), lookup.groups(limited));
        var stale = new AuthenticationDetails("default", "alice", List.of("app"), List.of(), null,
                List.of(), 1, "version-a", 1L);
        assertThrows(ServiceUnavailableException.class, () -> lookup.groups(stale));
    }

    @Test
    void refusesLocalOrMisdirectedAnswersToAnEvidenceLookup() {
        var lookup = new GroupLookup(iam, tokens, nanos::get, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
        var alice = new AuthenticationDetails("default", "alice", List.of("app"), List.of(), null,
                List.of(), 1, "version-a", 100L);
        iam.groupReply = new Iam.Reply(200, JSON.valueToTree(Map.of("subject", "alice", "groups", List.of("Ops"))));
        assertThrows(ServiceUnavailableException.class, () -> lookup.groups(alice));
        iam.groupReply = new Iam.Reply(200, JSON.valueToTree(Map.of("subject", "alice", "groups", List.of("Ops"),
                "evidence_id", "version-b")));
        assertThrows(ServiceUnavailableException.class, () -> lookup.groups(alice));
    }

    @Test
    void cutsToTheLimitAfterTheCache() throws Exception {
        assertEquals(Set.of("Ops"), lookup.groups(user("default", "bob", List.of("OPS", "unknown"))));
        assertEquals(ALL, lookup.groups(BOB));
        assertEquals(ALL, lookup.groups(user("default", "alice", null)));
        assertEquals(Set.of("Staff"), lookup.groups(user("default", "alice", List.of("staff"))));
        assertEquals(Set.of(), lookup.groups(user("default", "alice", List.of())));
        assertEquals(2, iam.lookups.get());
        assertEquals(1, iam.tokens.get());
    }

    @Test
    void groupsOutsideDefaultAreQualified() throws Exception {
        assertEquals(ALL, lookup.groups(BOB));
        assertEquals(Set.of("partners:Ops"), lookup.groups(user("partners", "Bob", List.of("ops"))));
        assertEquals(Set.of("partners:Ops", "partners:Staff"), lookup.groups(user("partners", "Bob", null)));
        assertEquals(2, iam.tokens.get());
        assertEquals(2, iam.lookups.get());
    }

    @Test
    void aDefaultMembershipCannotSupplyARealmPrefix() throws Exception {
        iam.groups = List.of("Ops", "partners:Ops");
        assertEquals(Set.of("Ops"), lookup.groups(BOB));
        assertEquals(Set.of(), lookup.groups(user("default", "Bob", List.of("partners:Ops"))));
        assertEquals(Set.of("partners:Ops", "partners:partners:Ops"), lookup.groups(user("partners", "Bob", null)));
    }

    @Test
    void sendsNothingForClientsOrToAnUntrustedRealm() throws Exception {
        assertEquals(Set.of(), lookup.groups(user("partners", "client:viewer", null)));
        assertThrows(ServiceUnavailableException.class, () -> lookup.groups(user("other", "bob", null)));
        assertEquals(0, iam.tokens.get());
        assertEquals(0, iam.lookups.get());
    }

    @Test
    void expiresGroupsAfterAMinuteAndTokensAMinuteEarly() throws Exception {
        assertEquals(ALL, lookup.groups(BOB));
        iam.groups = List.of("Staff");
        nanos.set(TimeUnit.SECONDS.toNanos(59));
        assertEquals(ALL, lookup.groups(BOB));
        nanos.set(TimeUnit.SECONDS.toNanos(60));
        assertEquals(Set.of("Staff"), lookup.groups(BOB));
        assertEquals(1, iam.tokens.get());
        nanos.set(TimeUnit.SECONDS.toNanos(119));
        lookup.groups(user("default", "alice", null));
        assertEquals(1, iam.tokens.get());
        nanos.set(TimeUnit.SECONDS.toNanos(120));
        lookup.groups(BOB);
        assertEquals(2, iam.tokens.get());
    }

    @Test
    void anOutageIsUnavailableNotNoGroups() throws Exception {
        iam.groupStatus = 503;
        assertThrows(ServiceUnavailableException.class, () -> lookup.groups(BOB));
        iam.groupStatus = 200;
        assertEquals(ALL, lookup.groups(BOB));
    }

    @Test
    void aUserWhoHasGoneHasNoGroups() throws Exception {
        assertEquals(ALL, lookup.groups(user("default", "alice", null)));
        iam.groupReply = new Iam.Reply(404, JSON.valueToTree(Map.of("error", "user_not_found")));
        assertEquals(Set.of(), lookup.groups(BOB));
        assertEquals(1, iam.tokens.get());
        assertEquals(2, iam.lookups.get());
    }

    @Test
    void aCachedServiceTokenDoesNotTurnAMissingRealmIntoAMissingUser() throws Exception {
        assertEquals(ALL, lookup.groups(user("default", "alice", null)));
        iam.groupReply = new Iam.Reply(404, JSON.valueToTree(Map.of("error", "not_found")));
        assertThrows(ServiceUnavailableException.class, () -> lookup.groups(BOB));
        iam.groupReply = new Iam.Reply(404, null);
        assertThrows(ServiceUnavailableException.class, () -> lookup.groups(BOB));
        iam.groupReply = null;
        assertEquals(ALL, lookup.groups(BOB));
        assertEquals(1, iam.tokens.get());
        assertEquals(4, iam.lookups.get());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"error\":null}", "{\"error\":{}}"})
    void malformedNotFoundRepliesAreUnavailable(String json) throws Exception {
        iam.groupReply = new Iam.Reply(404, JSON.readTree(json));
        assertThrows(ServiceUnavailableException.class, () -> lookup.groups(BOB));
        iam.groupReply = null;
        assertEquals(ALL, lookup.groups(BOB));
    }

    @Test
    void renewsTheServiceTokenOnceAfterA401() throws Exception {
        iam.rejections.set(1);
        assertEquals(ALL, lookup.groups(BOB));
        assertEquals(2, iam.tokens.get());
        assertEquals(2, iam.lookups.get());
    }

    @Test
    void aSecond401DropsTheReplacementAndFails() throws Exception {
        iam.rejections.set(2);
        assertThrows(ServiceUnavailableException.class, () -> lookup.groups(BOB));
        assertEquals(2, iam.tokens.get());
        assertEquals(2, iam.lookups.get());
        assertEquals(ALL, lookup.groups(BOB));
        assertEquals(3, iam.tokens.get());
    }

    @Test
    void aTokenRefusalIsNeverAUserAnswer() {
        iam.tokenStatus = 404;
        assertThrows(ServiceUnavailableException.class, () -> lookup.groups(BOB));
        assertEquals(0, iam.lookups.get());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"token_type\":null}", "{\"token_type\":42}"})
    void malformedTokenTypesAreUnavailable(String json) throws Exception {
        iam.tokenReply = new Iam.Reply(200, JSON.readTree(json));
        assertThrows(ServiceUnavailableException.class, () -> lookup.groups(BOB));
        assertEquals(0, iam.lookups.get());
        iam.tokenReply = null;
        assertEquals(ALL, lookup.groups(BOB));
    }

    @Test
    void neverForwardsANonBearerToken() {
        iam.type = "DPoP";
        assertThrows(ServiceUnavailableException.class, () -> lookup.groups(BOB));
        assertEquals(0, iam.lookups.get());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"subject\":\"Bob\"}", "{\"subject\":\"Bob\",\"groups\":[null]}",
            "{\"subject\":\"alice\",\"groups\":[\"Admin\"]}"})
    void malformedOrMisdirectedAnswersAreUnavailable(String json) {
        iam.groupReply = new Iam.Reply(200, JSON.readTree(json));
        assertThrows(ServiceUnavailableException.class, () -> lookup.groups(BOB));
    }

    @Test
    void warnsOnceAMinuteWithoutPrintingCredentials() {
        Logger logger = (Logger) LoggerFactory.getLogger("org.chthonios.core.auth");
        ListAppender<ILoggingEvent> events = new ListAppender<>();
        events.start();
        logger.addAppender(events);
        try {
            iam.groupStatus = 403;
            assertThrows(ServiceUnavailableException.class, () -> lookup.groups(BOB));
            nanos.set(TimeUnit.SECONDS.toNanos(59));
            assertThrows(ServiceUnavailableException.class, () -> lookup.groups(BOB));
            assertEquals(1, events.list.size());
            String message = events.list.getFirst().getFormattedMessage();
            assertTrue(message.contains("default"));
            assertTrue(message.contains("403"));
            nanos.set(TimeUnit.SECONDS.toNanos(60));
            iam.transportFailure = true;
            var failure = assertThrows(ServiceUnavailableException.class, () -> lookup.groups(BOB));
            assertNull(failure.getCause());
            assertFalse(failure.toString().contains("sensitive"));
            assertEquals(2, events.list.size());
            for (var event : events.list) {
                assertFalse(event.getFormattedMessage().contains("sensitive"));
                assertNull(event.getThrowableProxy());
            }
        } finally {
            logger.detachAppender(events);
            events.stop();
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {200, 503})
    void twentyCallersMakeOneLookup(int status) throws Exception {
        iam.groupStatus = status;
        iam.release = new CountDownLatch(1);
        List<FutureTask<Set<String>>> results = new ArrayList<>();
        List<Thread> threads = new ArrayList<>();
        try {
            for (int i = 0; i < 20; i++) {
                FutureTask<Set<String>> result = new FutureTask<>(() -> lookup.groups(BOB));
                results.add(result);
                threads.add(Thread.ofPlatform().daemon().start(result));
                if (i == 0) {
                    assertTrue(iam.started.await(5, TimeUnit.SECONDS));
                }
            }
            // The first thread is held in IAM. Wait for the others to join it, including when the answer fails.
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (threads.stream().skip(1).anyMatch(t -> t.getState() != Thread.State.WAITING)) {
                assertTrue(System.nanoTime() < deadline, "other callers did not wait for the lookup");
                Thread.sleep(5);
            }
            iam.release.countDown();
            for (var result : results) {
                if (status == 200) {
                    assertEquals(ALL, result.get(5, TimeUnit.SECONDS));
                } else {
                    var failure = assertThrows(ExecutionException.class, () -> result.get(5, TimeUnit.SECONDS));
                    assertInstanceOf(ServiceUnavailableException.class, failure.getCause());
                }
            }
            assertEquals(1, iam.lookups.get());
            assertEquals(1, iam.tokens.get());
        } finally {
            iam.release.countDown();
            for (Thread thread : threads) {
                thread.interrupt();
                thread.join(5000);
                assertFalse(thread.isAlive());
            }
        }
    }

    private static class StubIam extends Iam {
        final AtomicInteger tokens = new AtomicInteger();
        final AtomicInteger lookups = new AtomicInteger();
        final AtomicInteger rejections = new AtomicInteger();
        final CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(0);
        String type = "Bearer";
        int tokenStatus = 200;
        int groupStatus = 200;
        boolean transportFailure;
        List<String> groups = List.of("Ops", "Staff");
        Reply tokenReply;
        Reply groupReply;

        @Override
        public Reply call(String realm, String operation, String authorization, Map<String, ?> parameters)
                throws Exception {
            if ("token".equals(operation)) {
                assertTrue(Iam.basic("app", "secret").equals(authorization));
                assertEquals(Map.of("grant_type", "client_credentials", "resource", "https://iam.test",
                        "scope", "iam:groups"), parameters);
                int number = tokens.incrementAndGet();
                if (tokenReply != null) {
                    return tokenReply;
                }
                if (tokenStatus != 200) {
                    return new Reply(tokenStatus, JSON.valueToTree(Map.of("error", "not_found")));
                }
                return new Reply(200, JSON.valueToTree(Map.of("access_token", realm + "-sensitive-" + number,
                        "token_type", type, "expires_in", 180, "scope", "iam:groups")));
            }
            assertEquals("groups", operation);
            assertTrue(Iam.bearer(realm + "-sensitive-" + tokens.get()).equals(authorization));
            if (parameters.containsKey("evidence_id")) {
                assertEquals(Map.of("subject", "alice", "evidence_id", "version-a"), parameters);
            } else {
                assertEquals(Set.of("subject"), parameters.keySet());
            }
            String subject = (String) parameters.get("subject");
            assertTrue(List.of("Bob", "bob", "alice").contains(subject));
            lookups.incrementAndGet();
            started.countDown();
            assertTrue(release.await(10, TimeUnit.SECONDS));
            if (transportFailure) {
                throw new IOException("sensitive");
            }
            if (groupReply != null) {
                return groupReply;
            }
            int status = rejections.getAndDecrement() > 0 ? 401 : groupStatus;
            if (status != 200) {
                return new Reply(status, JSON.valueToTree(Map.of("error", "sensitive")));
            }
            return new Reply(200, JSON.valueToTree(parameters.containsKey("evidence_id")
                    ? Map.of("subject", subject, "groups", groups, "evidence_id", "version-a")
                    : Map.of("subject", subject, "groups", groups)));
        }
    }
}
