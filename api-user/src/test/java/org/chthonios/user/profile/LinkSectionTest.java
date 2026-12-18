package org.chthonios.user.profile;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.chthonios.core.model.user.LinkView;
import org.chthonios.core.model.user.SectionResult;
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
import org.chthonios.user.spi.*;
import org.chthonios.user.spi.link.LinkCandidate;
import org.chthonios.user.spi.link.LinkMethod;
import org.chthonios.user.spi.link.LinkProvider;
import org.chthonios.user.spi.link.LinkProviderFactory;
import org.chthonios.user.spi.link.LinkUnavailableException;
import org.chthonios.user.store.LinkStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class LinkSectionTest {
    private static final List<String> BUSY = List.of("p1", "p2", "p3", "p4", "p5", "p6");

    private static final class NoCache implements SnapshotCache {
        public Optional<DirectorySnapshot> get(String realm) { return Optional.empty(); }
        public void put(String realm, DirectorySnapshot snapshot, Duration ttl) {}
    }

    /** One directory with two people and a service account; anchors can change between scans. */
    private static final class Source implements DirectorySource {
        final Map<String, String> anchors = new ConcurrentHashMap<>(Map.of("alice", "a1", "bob", "b1",
                "svc-build", "s1"));

        public String name() { return "corp"; }

        public DirectoryScan scan(String realm) {
            return new DirectoryScan(List.of(
                    principal("alice", PrincipalKind.PERSON), principal("bob", PrincipalKind.PERSON),
                    principal("svc-build", PrincipalKind.SERVICE)), List.of());
        }

        private SourcePrincipal principal(String subject, PrincipalKind kind) {
            return new SourcePrincipal(subject, anchors.get(subject), kind, "Name of " + subject, null, null, null,
                    null, null, null, null, null, null);
        }
    }

    private final AtomicInteger running = new AtomicInteger();
    private final AtomicInteger maxObservedConcurrency = new AtomicInteger();
    private final Map<String, AtomicInteger> summaries = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> matches = new ConcurrentHashMap<>();

    /** Behaves by name: slow never answers, refuses is unavailable, busy instances take a while to match. */
    private final class Provider implements LinkProvider {
        private final String name;

        Provider(String name) { this.name = name; }

        public String name() { return name; }

        public Set<LinkMethod> methods() { return Set.of(LinkMethod.ADMIN, LinkMethod.ATTRIBUTE); }

        public JsonNode summary(String externalId) throws LinkUnavailableException {
            summaries.computeIfAbsent(name, n -> new AtomicInteger()).incrementAndGet();
            switch (name) {
                case "slow" -> sleep(Duration.ofSeconds(30));
                case "refuses" -> throw new LinkUnavailableException("Refused");
                default -> { }
            }
            return JsonNodeFactory.instance.objectNode().put("username", externalId);
        }

        public List<LinkCandidate> match(SourcePrincipal principal) {
            matches.computeIfAbsent(name, n -> new AtomicInteger()).incrementAndGet();
            if (BUSY.contains(name)) {
                int now = running.incrementAndGet();
                maxObservedConcurrency.accumulateAndGet(now, Math::max);
                try {
                    sleep(Duration.ofMillis(400));
                } finally {
                    running.decrementAndGet();
                }
                return List.of();
            }
            if (!name.equals("fine")) return List.of();
            return List.of(new LinkCandidate("candidate-" + principal.subject(),
                    JsonNodeFactory.instance.objectNode().put("username", "maybe")));
        }

        private static void sleep(Duration duration) {
            try {
                Thread.sleep(duration);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted");
            }
        }
    }

    private final Source corp = new Source();
    private SnapshotStore snapshots;
    private JdbcTemplate jdbc;
    private LinkStore store;
    private LinkService links;
    private ProfileService profiles;

    @BeforeEach
    void setUp() throws Exception {
        var settings = new UserSettings(
                Map.of("default", new UserSettings.Realm(List.of("corp"), List.of("slow", "refuses", "fine", "work")),
                        "busy", new UserSettings.Realm(List.of("corp"), BUSY)),
                Map.of("corp", Map.of("type", "fake")),
                Map.ofEntries(Map.entry("slow", Map.of("type", "fake")), Map.entry("refuses", Map.of("type", "fake")),
                        Map.entry("fine", Map.of("type", "fake")), Map.entry("work", Map.of("type", "fake")),
                        Map.entry("p1", Map.of("type", "fake")), Map.entry("p2", Map.of("type", "fake")),
                        Map.entry("p3", Map.of("type", "fake")), Map.entry("p4", Map.of("type", "fake")),
                        Map.entry("p5", Map.of("type", "fake")), Map.entry("p6", Map.of("type", "fake"))));
        DirectorySourceFactory sources = new DirectorySourceFactory() {
            public String type() { return "fake"; }
            public DirectorySource create(SourceConfiguration config) { return corp; }
        };
        LinkProviderFactory providers = new LinkProviderFactory() {
            public String type() { return "fake"; }
            public LinkProvider create(SourceConfiguration config) { return new Provider(config.name()); }
        };
        var clock = Clock.systemUTC();
        snapshots = new SnapshotStore(new DirectoryCatalog(settings, List.of(sources)),
                new DirectoryMerger(new SimpleMeterRegistry(), clock), new NoCache(), clock, Duration.ofMinutes(15));
        var directory = new DirectoryService(snapshots);
        var owner = new OwnerProvider(directory);
        var ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        new UserDatabase().userFlyway(ds);
        jdbc = new JdbcTemplate(ds);
        store = new LinkStore(jdbc, clock);
        var catalog = new LinkCatalog(settings, List.of(providers), owner);
        links = new LinkService(store, catalog, directory, new ReuseGuard(store, directory), clock);
        profiles = new ProfileService(directory, List.of(new DirectorySection(directory)), links, catalog, 8,
                Duration.ofSeconds(2));
    }

    private static SectionResult section(UserProfile profile, String name) {
        return profile.sections().stream().filter(s -> s.name().equals(name)).findFirst().orElseThrow();
    }

    private static String status(UserProfile profile, String name) {
        return section(profile, name).status();
    }

    private static LinkView link(UserProfile profile, String instance) {
        return profile.links().stream().filter(l -> l.instance().equals(instance)).findFirst().orElseThrow();
    }

    private static String ownerOf(UserProfile profile) {
        return profile.owner().summary().get("subject").stringValue();
    }

    private String stored(String subject, String instance) {
        return store.find("default", subject, instance).orElseThrow().status();
    }

    private int rowsMatchingCandidates() {
        return jdbc.queryForObject("select count(*) from user_links where external_id like 'candidate-%'",
                Integer.class);
    }

    private int calls(Map<String, AtomicInteger> counts, String name) {
        return counts.getOrDefault(name, new AtomicInteger()).get();
    }

    @Test
    void linksInProfiles() throws Exception {
        for (var instance : List.of("slow", "refuses", "fine", "work")) {
            links.assertLink("default", "alice", instance, "alice-" + instance, "admin1");
        }
        links.suspend("default", "alice", "work", "admin1");
        links.assertLink("default", "svc-build", "owner", "alice", "admin1");

        var self = profiles.profile("default", "alice", false).orElseThrow();
        var full = profiles.profile("default", "alice", true).orElseThrow();
        for (var profile : List.of(self, full)) {
            // A slow provider is unknown, a refusing one failed; neither fails the profile or the other sections.
            assertEquals("unknown", status(profile, "slow"));
            assertEquals("failed", status(profile, "refuses"));
            assertEquals("ok", status(profile, "fine"));
            assertEquals("ok", status(profile, "work"));
            assertEquals("ok", status(profile, "directory"));
            assertEquals("verified", link(profile, "fine").status());
            assertEquals("admin", link(profile, "fine").method());
            assertNotNull(link(profile, "fine").verifiedAt());
            assertEquals("alice-fine", link(profile, "fine").summary().get("username").stringValue());
            assertEquals("suspended", link(profile, "work").status());
            assertNull(link(profile, "work").summary());
            // A section that cannot load keeps reporting the stored link, without a summary.
            assertEquals("verified", link(profile, "slow").status());
            assertNull(link(profile, "slow").summary());
            assertEquals("verified", link(profile, "refuses").status());
            assertNull(link(profile, "refuses").summary());
            assertEquals(List.of("slow", "refuses", "fine", "work"),
                    profile.links().stream().map(LinkView::instance).toList());
            assertNull(profile.owner());
            assertTrue(profile.sections().stream().noneMatch(s -> s.name().equals("owner")));
            assertEquals("alice-fine", section(profile, "fine").body().get("summary").get("username").stringValue());
        }
        // A suspended link's account is never fetched.
        assertEquals(0, calls(summaries, "work"));
        // A failure never changes stored status.
        assertEquals("verified", stored("alice", "slow"));
        assertEquals("verified", stored("alice", "refuses"));

        // Unverified matches only for a full viewer, labelled, and never stored.
        assertTrue(self.unverified().isEmpty());
        assertFalse(section(self, "fine").body().has("unverified"));
        assertEquals(1, calls(matches, "fine"));
        assertEquals(1, full.unverified().size());
        assertEquals("unverified", full.unverified().getFirst().label());
        assertEquals("fine", full.unverified().getFirst().instance());
        assertEquals("candidate-alice", full.unverified().getFirst().externalId());
        assertEquals("candidate-alice",
                section(full, "fine").body().get("unverified").get(0).get("externalId").stringValue());
        assertEquals(0, rowsMatchingCandidates());

        // A service account shows its owner, not as a link.
        var svcProfile = profiles.profile("default", "svc-build", false).orElseThrow();
        assertEquals("alice", ownerOf(svcProfile));
        assertEquals("verified", svcProfile.owner().status());
        assertEquals("owner", svcProfile.owner().instance());
        assertEquals("ok", status(svcProfile, "owner"));
        assertTrue(svcProfile.links().isEmpty());

        // Revoked links do not appear. A reused username never sees the earlier person's link, which the guard
        // suspends and keeps for an administrator.
        links.assertLink("default", "bob", "work", "bob-work", "admin1");
        links.revoke("default", "bob", "work", "admin1");
        links.assertLink("default", "bob", "fine", "bob-fine", "admin1");
        corp.anchors.put("bob", "b2");
        assertTrue(snapshots.refresh("default"));
        int fineSummaries = calls(summaries, "fine");
        var reused = profiles.profile("default", "bob", false).orElseThrow();
        assertTrue(reused.links().isEmpty());
        assertEquals("ok", status(reused, "fine"));
        assertFalse(section(reused, "fine").body().has("summary"));
        assertEquals(fineSummaries, calls(summaries, "fine"));
        assertEquals("suspended", stored("bob", "fine"));

        // One limit of 8 concurrent loads is shared by every profile request.
        var pool = Executors.newFixedThreadPool(2);
        try {
            var first = pool.submit(() -> profiles.profile("busy", "alice", true).orElseThrow());
            var second = pool.submit(() -> profiles.profile("busy", "bob", true).orElseThrow());
            for (var profile : List.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS))) {
                for (var name : BUSY) assertEquals("ok", status(profile, name));
            }
        } finally {
            pool.shutdownNow();
        }
        int maxObservedConcurrencyAcrossTwoProfiles = maxObservedConcurrency.get();
        assertEquals(8, maxObservedConcurrencyAcrossTwoProfiles);
        for (var name : BUSY) assertEquals(2, calls(matches, name));
    }

    @Test
    void sectionsAreFailedWhenLinksCannotBeRead() throws Exception {
        links.assertLink("default", "alice", "fine", "alice-fine", "admin1");
        jdbc.execute("alter table user_links rename to user_links_gone");
        var profile = profiles.profile("default", "alice", true).orElseThrow();
        for (var name : List.of("slow", "refuses", "fine", "work")) assertEquals("failed", status(profile, name));
        assertEquals("ok", status(profile, "directory"));
        assertTrue(profile.links().isEmpty());
        assertTrue(profile.unverified().isEmpty());
        assertEquals(0, calls(summaries, "fine"));
    }

    private static List<String> names(UserProfile profile) {
        var names = new ArrayList<String>();
        profile.sections().forEach(s -> names.add(s.name()));
        return names;
    }

    @Test
    void sectionsAppearInNameOrder() {
        var profile = profiles.profile("default", "alice", false).orElseThrow();
        assertEquals(List.of("directory", "fine", "refuses", "slow", "work"), names(profile));
    }
}
