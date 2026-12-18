package org.chthonios.user.profile;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.chthonios.core.model.user.UserProfile;
import org.chthonios.user.conf.DirectoryCatalog;
import org.chthonios.user.conf.LinkCatalog;
import org.chthonios.user.conf.UserDatabase;
import org.chthonios.user.conf.UserSettings;
import org.chthonios.user.directory.DirectoryMerger;
import org.chthonios.user.directory.DirectoryService;
import org.chthonios.user.directory.DirectorySnapshot;
import org.chthonios.user.directory.SnapshotCache;
import org.chthonios.user.directory.SnapshotStore;
import org.chthonios.user.link.LinkService;
import org.chthonios.user.link.OwnerProvider;
import org.chthonios.user.link.ReuseGuard;
import org.chthonios.user.store.LinkStore;
import org.chthonios.user.spi.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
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
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(OutputCaptureExtension.class)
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

    /** A profile service over the directory, with only the built-in owner link instance. */
    private static ProfileService service(DirectoryService directory, List<ProfileSection> sections) {
        var settings = new UserSettings(Map.of("default", new UserSettings.Realm(List.of("corp"))),
                Map.of("corp", Map.of("type", "fake")));
        var owner = new OwnerProvider(directory);
        var ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        try {
            new UserDatabase().userFlyway(ds);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        var store = new LinkStore(new JdbcTemplate(ds), Clock.systemUTC());
        var catalog = new LinkCatalog(settings, List.of(), owner);
        var links = new LinkService(store, catalog, directory, new ReuseGuard(store, directory), Clock.systemUTC());
        return new ProfileService(directory, sections, links, catalog, 8, Duration.ofSeconds(5));
    }

    private final AtomicInteger running = new AtomicInteger();
    private final AtomicInteger maxObservedConcurrency = new AtomicInteger();

    private ProfileSection fake(String name, Supplier<JsonNode> body) {
        return new ProfileSection() {
            public String name() { return name; }
            public boolean applies(SourcePrincipal p) { return true; }
            public JsonNode load(String realm, SourcePrincipal p, ProfileSection.Viewer viewer) {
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
        ProfileService service = service(directory, sections);

        long start = System.nanoTime();
        var profile = service.profile("default", "alice", false).orElseThrow();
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

        var quick = service(directory, List.of(new DirectorySection(directory)));
        assertEquals("alice", quick.profile("default", "ALICE", false).orElseThrow().subject());
        assertEquals(List.of("builders"), quick.profile("default", "ALICE", false).orElseThrow().groups());
        service = quick;
        assertNull(service.profile("default", "svc-build", false).orElseThrow().card());
        assertEquals("service", service.profile("default", "svc-build", false).orElseThrow().kind());
        assertTrue(service.profile("default", "nobody", false).isEmpty());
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
        var service = service(directory, List.of(new DirectorySection(directory)));

        var fresh = service.profile("default", "alice", false).orElseThrow();
        assertEquals("ok", status(fresh, "directory"));
        assertFalse(fresh.stale());

        source.fail.set(true);
        clock.advance(TTL.plusMinutes(1));
        var stale = service.profile("default", "alice", false).orElseThrow();
        assertEquals("unknown", status(stale, "directory"));
        assertTrue(stale.stale());
        assertEquals(fresh.snapshotAt(), stale.snapshotAt());
    }

    @Test
    void sectionsSeeTheViewerAndCarryTheirBody() {
        var directory = directory(new FakeSource(), Clock.systemUTC());
        var seen = new AtomicReference<ProfileSection.Viewer>();
        ProfileSection viewing = new ProfileSection() {
            public String name() { return "viewing"; }
            public boolean applies(SourcePrincipal p) { return true; }
            public JsonNode load(String realm, SourcePrincipal p, Viewer viewer) {
                seen.set(viewer);
                return JsonNodeFactory.instance.objectNode().put("full", viewer.full());
            }
        };
        var service = service(directory, List.of(viewing));

        var self = service.profile("default", "ALICE", false).orElseThrow();
        assertEquals(new ProfileSection.Viewer("ALICE", false), seen.get());
        assertFalse(self.sections().getFirst().body().get("full").booleanValue());
        var other = service.profile("default", "alice", new ProfileSection.Viewer("bob", true)).orElseThrow();
        assertEquals(new ProfileSection.Viewer("bob", true), seen.get());
        assertTrue(other.sections().getFirst().body().get("full").booleanValue());
        assertTrue(other.links().isEmpty());
        assertTrue(other.unverified().isEmpty());
        assertNull(other.owner());
    }

    /** Unreadable links leave the link sections failed, and the operator one fixed warning with no values in it. */
    @Test
    void unreadableLinksWarnWithoutValues(CapturedOutput output) {
        var directory = directory(new FakeSource(), Clock.systemUTC());
        var settings = new UserSettings(Map.of("default", new UserSettings.Realm(List.of("corp"))),
                Map.of("corp", Map.of("type", "fake")));
        var owner = new OwnerProvider(directory);
        var ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        try {
            new UserDatabase().userFlyway(ds);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        var jdbc = new JdbcTemplate(ds);
        var store = new LinkStore(jdbc, Clock.systemUTC());
        var catalog = new LinkCatalog(settings, List.of(), owner);
        var links = new LinkService(store, catalog, directory, new ReuseGuard(store, directory), Clock.systemUTC());
        var service = new ProfileService(directory, List.of(), links, catalog, 8, Duration.ofSeconds(5));
        jdbc.execute("drop table user_links");

        var profile = service.profile("default", "alice", false).orElseThrow();
        assertNull(profile.owner());
        String log = output.getAll();
        assertTrue(log.contains("WARN"), log);
        assertTrue(log.contains("Linked accounts could not be read for a profile (BadSqlGrammarException)"), log);
        assertFalse(log.contains("user_links"), "logged the cause");
        assertFalse(log.contains("alice"), "logged the subject");
    }
}
