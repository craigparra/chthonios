package org.chthonios.user.profile;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.chthonios.core.model.user.UserProfile;
import org.chthonios.user.conf.DirectoryCatalog;
import org.chthonios.user.conf.UserSettings;
import org.chthonios.user.directory.DirectoryMerger;
import org.chthonios.user.directory.DirectoryService;
import org.chthonios.user.directory.DirectorySnapshot;
import org.chthonios.user.directory.SnapshotCache;
import org.chthonios.user.directory.SnapshotStore;
import org.chthonios.user.spi.*;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

class ProfileServiceTest {

    private static final Duration TTL = Duration.ofMinutes(15);

    private static final class MutableClock extends Clock {
        private volatile Instant now = Instant.parse("2026-12-18T00:00:00Z");
        void advance(Duration duration) { now = now.plus(duration); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    private static final class NoCache implements SnapshotCache {
        public Optional<DirectorySnapshot> get(String realm) { return Optional.empty(); }
        public void put(String realm, DirectorySnapshot snapshot, Duration ttl) {}
    }

    private static final class FakeSource implements DirectorySource {
        final AtomicBoolean fail = new AtomicBoolean();
        public String name() { return "corp"; }
        public DirectoryScan scan(String realm) throws SourceUnavailableException {
            if (fail.get()) throw new SourceUnavailableException("Directory source unavailable");
            return new DirectoryScan(List.of(
                    new SourcePrincipal("alice", "a", PrincipalKind.PERSON, "Alice", null, null, null, null, null,
                            null, null, null, null),
                    new SourcePrincipal("svc-build", "s", PrincipalKind.SERVICE, "Build", null, null, null, null,
                            null, null, null, null, null)),
                    List.of(new SourceGroup("builders", null, Set.of("alice", "svc-build"))));
        }
    }

    private static DirectoryService directory(FakeSource source, Clock clock) {
        var settings = new UserSettings(Map.of("default", new UserSettings.Realm(List.of("corp"))),
                Map.of("corp", Map.of("type", "fake")));
        DirectorySourceFactory factory = new DirectorySourceFactory() {
            public String type() { return "fake"; }
            public DirectorySource create(SourceConfiguration config) { return source; }
        };
        var catalog = new DirectoryCatalog(settings, List.of(factory));
        var store = new SnapshotStore(catalog, new DirectoryMerger(new SimpleMeterRegistry(), clock), new NoCache(),
                clock, TTL);
        return new DirectoryService(store);
    }

    private final AtomicInteger running = new AtomicInteger();
    private final AtomicInteger maxObservedConcurrency = new AtomicInteger();

    private ProfileSection fake(String name, Supplier<JsonNode> body) {
        return new ProfileSection() {
            public String name() { return name; }
            public boolean applies(SourcePrincipal p) { return true; }
            public JsonNode load(String realm, SourcePrincipal p) {
                int now = running.incrementAndGet();
                maxObservedConcurrency.accumulateAndGet(now, Math::max);
                try {
                    Thread.sleep(300);
                    return body.get();
                } catch (InterruptedException e) {
                    throw new IllegalStateException("secret cn=alice,dc=corp", e);
                } finally {
                    running.decrementAndGet();
                }
            }
        };
    }

    private static JsonNode ok() { return JsonNodeFactory.instance.objectNode(); }

    private static String status(UserProfile profile, String name) {
        return profile.sections().stream().filter(s -> s.name().equals(name)).findFirst().orElseThrow().status();
    }

    private static long count(UserProfile profile, String status) {
        return profile.sections().stream().filter(s -> s.status().equals(status)).count();
    }

    @Test
    void isolatesSlowAndFailingSections() {
        var directory = directory(new FakeSource(), Clock.systemUTC());
        var sections = new ArrayList<ProfileSection>();
        sections.add(new DirectorySection(directory));
        sections.add(fake("slow", () -> {
            try {
                Thread.sleep(Duration.ofSeconds(30));
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            return ok();
        }));
        sections.add(fake("throws", () -> { throw new IllegalStateException("cn=alice,dc=corp ldap://host"); }));
        sections.add(fake("nulls", () -> null));
        sections.add(fake("interrupted", () -> {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted");
        }));
        for (var name : List.of("a", "b", "c", "d", "e", "f")) sections.add(fake(name, FakeOk.INSTANCE));
        ProfileService service = new ProfileService(directory, sections, 8, Duration.ofSeconds(5));

        long start = System.nanoTime();
        var profile = service.profile("default", "alice").orElseThrow();
        var elapsed = Duration.ofNanos(System.nanoTime() - start);

        assertEquals("unknown", status(profile, "slow"));
        assertEquals("failed", status(profile, "throws"));
        assertEquals("failed", status(profile, "nulls"));
        assertEquals("failed", status(profile, "interrupted"));
        assertEquals(7, count(profile, "ok"));
        assertEquals("ok", status(profile, "directory"));
        assertTrue(elapsed.compareTo(Duration.ofSeconds(6)) < 0, "took " + elapsed);
        assertEquals(profile.sections().stream().map(s -> s.name()).sorted().toList(),
                profile.sections().stream().map(s -> s.name()).toList());
        for (var section : profile.sections()) {
            if (section.error() != null) assertFalse(section.error().contains("cn="), section.error());
        }
        assertEquals(List.of("builders"), profile.groups());
        assertEquals("person", profile.kind());
        assertEquals("Alice", profile.card().displayName());
        assertEquals(8, maxObservedConcurrency.get());

        var quick = new ProfileService(directory, List.of(new DirectorySection(directory)), 8, Duration.ofSeconds(5));
        assertEquals("alice", quick.profile("default", "ALICE").orElseThrow().subject());
        assertEquals(List.of("builders"), quick.profile("default", "ALICE").orElseThrow().groups());
        service = quick;
        assertNull(service.profile("default", "svc-build").orElseThrow().card());
        assertEquals("service", service.profile("default", "svc-build").orElseThrow().kind());
        assertTrue(service.profile("default", "nobody").isEmpty());
    }

    private enum FakeOk implements Supplier<JsonNode> {
        INSTANCE;
        public JsonNode get() { return ok(); }
    }

    @Test
    void directorySectionIsUnknownWhenSnapshotIsStale() {
        var clock = new MutableClock();
        var source = new FakeSource();
        var directory = directory(source, clock);
        var service = new ProfileService(directory, List.of(new DirectorySection(directory)), 8,
                Duration.ofSeconds(5));

        var fresh = service.profile("default", "alice").orElseThrow();
        assertEquals("ok", status(fresh, "directory"));
        assertFalse(fresh.stale());

        source.fail.set(true);
        clock.advance(TTL.plusMinutes(1));
        var stale = service.profile("default", "alice").orElseThrow();
        assertEquals("unknown", status(stale, "directory"));
        assertTrue(stale.stale());
        assertEquals(fresh.snapshotAt(), stale.snapshotAt());
    }
}
