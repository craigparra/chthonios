package org.chthonios.user.link;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.chthonios.core.lang.ServiceUnavailableException;
import org.chthonios.user.conf.DirectoryCatalog;
import org.chthonios.user.conf.LinkCatalog;
import org.chthonios.user.conf.UserDatabase;
import org.chthonios.user.conf.UserSettings;
import org.chthonios.user.directory.DirectoryMerger;
import org.chthonios.user.directory.DirectoryService;
import org.chthonios.user.directory.DirectorySnapshot;
import org.chthonios.user.directory.SnapshotCache;
import org.chthonios.user.directory.SnapshotStore;
import org.chthonios.user.spi.*;
import org.chthonios.user.spi.link.LinkMethod;
import org.chthonios.user.spi.link.LinkProvider;
import org.chthonios.user.spi.link.LinkProviderFactory;
import org.chthonios.user.spi.link.LinkUnavailableException;
import org.chthonios.user.store.LinkConflictException;
import org.chthonios.user.store.LinkEvent;
import org.chthonios.user.store.LinkRecord;
import org.chthonios.user.store.LinkStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class LinkServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-18T02:34:56Z");

    private static final class NoCache implements SnapshotCache {
        public Optional<DirectorySnapshot> get(String realm) { return Optional.empty(); }
        public void put(String realm, DirectorySnapshot snapshot, Duration ttl) {}
    }

    /** A source whose anchors can change between scans. */
    private static final class Source implements DirectorySource {
        private final String name;
        private final Map<String, PrincipalKind> kinds;
        final Set<String> left = ConcurrentHashMap.newKeySet();
        /** How the source spells a subject now, when it has re-cased it. */
        final Map<String, String> spelling = new ConcurrentHashMap<>();
        final Map<String, String> anchors = new ConcurrentHashMap<>();

        Source(String name, Map<String, PrincipalKind> kinds) {
            this.name = name;
            this.kinds = kinds;
            kinds.keySet().forEach(subject -> anchors.put(subject, subject + "-1"));
        }

        public String name() { return name; }

        public DirectoryScan scan(String realm) {
            var principals = new ArrayList<SourcePrincipal>();
            kinds.forEach((subject, kind) -> {
                if (left.contains(subject)) return;
                principals.add(new SourcePrincipal(spelling.getOrDefault(subject, subject), anchors.get(subject),
                        kind, "Name of " + subject,
                        subject + "@corp.test", "Engineer", "Engineering", null, null, null, null, null, null));
            });
            return new DirectoryScan(principals, List.of());
        }
    }

    private record Provider(String name, Set<LinkMethod> methods) implements LinkProvider {
        public JsonNode summary(String externalId) { return JsonNodeFactory.instance.objectNode(); }

        /** The {@code numbered} instance writes its IDs without leading zeros, as a provider with numeric IDs might. */
        @Override public String canonical(String externalId) {
            var checked = LinkProvider.super.canonical(externalId);
            return name.equals("numbered") ? checked.replaceFirst("^0+(?=.)", "") : checked;
        }
    }

    private final Source corp = new Source("corp", Map.ofEntries(
            Map.entry("alice", PrincipalKind.PERSON),
            Map.entry("bob", PrincipalKind.PERSON),
            Map.entry("carol", PrincipalKind.PERSON),
            Map.entry("dave", PrincipalKind.PERSON),
            Map.entry("svc-build", PrincipalKind.SERVICE),
            Map.entry("svc-other", PrincipalKind.SERVICE),
            Map.entry("svc-deploy", PrincipalKind.SERVICE),
            Map.entry("erin", PrincipalKind.PERSON),
            Map.entry("Frank", PrincipalKind.PERSON),
            Map.entry("Gina", PrincipalKind.PERSON),
            Map.entry("root-admin", PrincipalKind.PRIVILEGED)));
    private final Source guests = new Source("guests", Map.of("guest1", PrincipalKind.PERSON));
    private SnapshotStore snapshots;
    private LinkStore store;
    private OwnerProvider owner;
    private LinkService service;

    @BeforeEach
    void setUp() throws Exception {
        var settings = new UserSettings(
                Map.of("default", new UserSettings.Realm(List.of("corp"), List.of("gitlab", "readonly", "numbered")),
                        "partner", new UserSettings.Realm(List.of("guests"), List.of())),
                Map.of("corp", Map.of("type", "fake"), "guests", Map.of("type", "fake")),
                Map.of("gitlab", Map.of("type", "fake", "methods", "ADMIN,OAUTH"),
                        "readonly", Map.of("type", "fake", "methods", "ATTRIBUTE"),
                        "numbered", Map.of("type", "fake", "methods", "ADMIN,OAUTH")));
        DirectorySourceFactory sources = new DirectorySourceFactory() {
            public String type() { return "fake"; }
            public DirectorySource create(SourceConfiguration config) {
                return config.name().equals("corp") ? corp : guests;
            }
        };
        LinkProviderFactory providers = new LinkProviderFactory() {
            public String type() { return "fake"; }
            public LinkProvider create(SourceConfiguration config) {
                var methods = new java.util.HashSet<LinkMethod>();
                for (var method : config.settings().get("methods").split(",")) methods.add(LinkMethod.valueOf(method));
                return new Provider(config.name(), Set.copyOf(methods));
            }
        };
        var clock = Clock.fixed(NOW, ZoneOffset.UTC);
        snapshots = new SnapshotStore(new DirectoryCatalog(settings, List.of(sources)),
                new DirectoryMerger(new SimpleMeterRegistry(), clock), new NoCache(), clock, Duration.ofMinutes(15));
        var directory = new DirectoryService(snapshots);
        owner = new OwnerProvider(directory);
        var ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        new UserDatabase().userFlyway(ds);
        store = new LinkStore(new JdbcTemplate(ds), clock);
        var links = new LinkCatalog(settings, List.of(providers), owner);
        service = new LinkService(store, links, directory, new ReuseGuard(store, directory), clock);
    }

    private void reanchor(String subject) {
        corp.anchors.put(subject, subject + "-2");
        assertTrue(snapshots.refresh("default"));
    }

    private static LinkRecord only(List<LinkRecord> links) {
        assertEquals(1, links.size());
        return links.getFirst();
    }

    private long eventCount(String action) {
        return store.events("default").stream().map(LinkEvent::action).filter(action::equals).count();
    }

    /** Runs the tasks together and returns each outcome: the result or the exception. */
    private static List<Object> together(List<Callable<Object>> tasks) throws Exception {
        var pool = Executors.newFixedThreadPool(tasks.size());
        try {
            var gate = new CountDownLatch(1);
            var futures = new ArrayList<Future<Object>>();
            for (var task : tasks) {
                futures.add(pool.submit(() -> {
                    gate.await();
                    try {
                        return task.call();
                    } catch (Exception failure) {
                        return failure;
                    }
                }));
            }
            gate.countDown();
            var outcomes = new ArrayList<>();
            for (var future : futures) outcomes.add(future.get(20, TimeUnit.SECONDS));
            return outcomes;
        } finally {
            pool.shutdownNow();
        }
    }

    @SuppressWarnings("unchecked")
    private static List<LinkRecord> records(Object outcome) {
        assertInstanceOf(List.class, outcome);
        return (List<LinkRecord>) outcome;
    }

    private static long successes(List<Object> outcomes) {
        return outcomes.stream().filter(LinkRecord.class::isInstance).count();
    }

    @Test
    void assertSuspendRevokeAndReuse() throws Exception {
        // An administrator asserts alice's GitLab account; the anchor is qualified by the source that supplied her.
        var alice = service.assertLink("default", "alice", "gitlab", "101", "admin1");
        assertEquals("verified", alice.status());
        assertEquals("admin", alice.method());
        assertEquals("admin1", alice.assertedBy());
        assertEquals("corp:alice-1", alice.anchor());
        assertEquals(NOW, alice.verifiedAt());
        assertEquals(List.of(alice), service.links("default", "ALICE"));
        assertThrows(LinkConflictException.class, () -> service.assertLink("default", "bob", "gitlab", "101", "admin1"));

        // Owner links: from a service or privileged account to a person of the same realm.
        var owned = service.assertLink("default", "svc-build", "owner", "ALICE", "admin1");
        assertEquals("alice", owned.externalId());
        assertEquals("corp:alice-1", owned.externalAnchor());
        assertNull(alice.externalAnchor());
        // One person may own many accounts.
        assertEquals("alice", service.assertLink("default", "svc-deploy", "owner", "alice", "admin1").externalId());
        assertEquals("verified", service.assertLink("default", "root-admin", "owner", "bob", "admin1").status());
        assertThrows(IllegalArgumentException.class,
                () -> service.assertLink("default", "svc-build", "owner", "svc-other", "admin1"));
        assertThrows(IllegalArgumentException.class,
                () -> service.assertLink("default", "bob", "owner", "alice", "admin1"));
        assertThrows(IllegalArgumentException.class,
                () -> service.assertLink("default", "svc-other", "owner", "guest1", "admin1"));
        // A provider that does not offer administrator linking.
        assertThrows(IllegalArgumentException.class,
                () -> service.assertLink("default", "alice", "readonly", "r1", "admin1"));
        assertThrows(IllegalArgumentException.class, () -> service.assertLink("default", "bob", "gitlab", " ", "admin1"));
        // Subjects and instances outside the realm.
        assertThrows(NoSuchElementException.class,
                () -> service.assertLink("default", "guest1", "gitlab", "303", "admin1"));
        assertThrows(NoSuchElementException.class,
                () -> service.assertLink("partner", "alice", "owner", "guest1", "admin1"));
        assertThrows(NoSuchElementException.class,
                () -> service.assertLink("partner", "guest1", "gitlab", "303", "admin1"));
        assertTrue(service.links("partner", "alice").isEmpty());
        assertTrue(store.events("partner").isEmpty());

        // The owner's summary is their card, read from the realm's snapshot.
        var card = owner.summary("default", owned.externalId());
        assertEquals("Name of alice", card.get("displayName").stringValue());
        assertEquals("alice", card.get("subject").stringValue());
        assertFalse(card.has("anchor"));
        assertThrows(LinkUnavailableException.class, () -> owner.summary("partner", "alice"));
        assertThrows(LinkUnavailableException.class, () -> owner.summary("alice"));

        // OAuth links must come from the flow that proved the subject's current anchor.
        var bobAnchor = service.anchor("default", "bob");
        assertEquals("corp:bob-1", bobAnchor);
        assertThrows(IllegalArgumentException.class,
                () -> service.linkOAuth("default", "bob", "corp:alice-1", "gitlab", "202"));
        assertThrows(IllegalArgumentException.class,
                () -> service.linkOAuth("default", "bob", bobAnchor, "readonly", "202"));
        assertThrows(IllegalArgumentException.class,
                () -> service.linkOAuth("default", "svc-build", service.anchor("default", "svc-build"), "owner",
                        "bob"));
        var bob = service.linkOAuth("default", "bob", bobAnchor, "gitlab", "202");
        assertEquals("oauth", bob.method());
        assertNull(bob.assertedBy());
        assertEquals("verified", bob.status());

        // Suspend and revoke.
        assertEquals("suspended", service.suspend("default", "bob", "gitlab", "admin1").status());
        assertEquals("suspended", only(service.links("default", "bob")).status());
        assertEquals("revoked", service.revoke("default", "bob", "gitlab", "admin1").status());
        assertThrows(IllegalArgumentException.class, () -> service.suspend("default", "bob", "gitlab", "admin1"));
        assertThrows(NoSuchElementException.class, () -> service.revoke("default", "carol", "gitlab", "admin1"));
        assertThrows(NoSuchElementException.class, () -> service.suspend("default", "nobody", "gitlab", "admin1"));
        long suspendedByAdmin = eventCount("suspend");

        // The username alice is reused by a new person: every concurrent read sees her links suspended, written once.
        reanchor("alice");
        var reads = together(List.<Callable<Object>>of(
                () -> service.links("default", "alice"), () -> service.links("default", "alice"),
                () -> service.links("default", "alice"), () -> service.links("default", "alice")));
        for (var read : reads) assertEquals("suspended", only(records(read)).status());
        assertEquals("suspended", only(service.links("default", "alice")).status());
        assertEquals(1, eventCount("suspend") - suspendedByAdmin);
        // Her suspended link still holds the external ID.
        assertThrows(LinkConflictException.class, () -> service.assertLink("default", "bob", "gitlab", "101", "admin1"));
        // Owner links to the reused subject are suspended too: the new alice does not inherit her accounts.
        assertEquals("suspended", only(service.links("default", "svc-build")).status());
        assertEquals("suspended", only(service.links("default", "svc-deploy")).status());
        assertEquals(3, eventCount("suspend") - suspendedByAdmin);
        // The guard on its own: an absent principal suspends, a matching one leaves the link alone.
        var guard = new ReuseGuard(store, new DirectoryService(snapshots));
        var root = only(service.links("default", "root-admin"));
        assertEquals(root, guard.check("default", root, snapshots.current("default").orElseThrow()
                .principal("root-admin")));
        assertEquals("suspended", guard.check("default", root, Optional.empty()).status());
        assertEquals("suspended", only(service.links("default", "root-admin")).status());

        // An administrator re-verifies alice's link against her new anchor.
        var reverified = service.assertLink("default", "alice", "gitlab", "101", "admin2");
        assertEquals("verified", reverified.status());
        assertEquals("corp:alice-2", reverified.anchor());
        assertEquals("admin2", reverified.assertedBy());
        assertEquals(reverified, only(service.links("default", "alice")));

        // Leavers: their stored links stay readable, verified ones are suspended by the guard, and an administrator
        // can still suspend or revoke them.
        service.assertLink("default", "erin", "gitlab", "606", "admin1");
        service.assertLink("default", "frank", "gitlab", "707", "admin1");
        corp.left.addAll(Set.of("erin", "Frank"));
        assertTrue(snapshots.refresh("default"));
        assertThrows(NoSuchElementException.class, () -> service.anchor("default", "erin"));
        var erin = only(service.links("default", "erin"));
        assertEquals("suspended", erin.status());
        assertEquals("606", erin.externalId());
        assertEquals("revoked", service.revoke("default", "erin", "gitlab", "admin1").status());
        assertEquals("revoked", only(service.links("default", "erin")).status());
        // Frank's source spelled him with a capital; his leaver link is still found by the lower-case spelling.
        assertEquals("Frank", only(service.links("default", "frank")).subject());
        assertEquals("suspended", service.suspend("default", "frank", "gitlab", "admin1").status());
        assertEquals("revoked", service.revoke("default", "frank", "gitlab", "admin1").status());
        assertThrows(NoSuchElementException.class, () -> service.revoke("default", "frank", "readonly", "admin1"));

        // A mixed-case subject keeps its source's spelling and is found by any capitals.
        var gina = service.assertLink("default", "gina", "gitlab", "808", "admin1");
        assertEquals("Gina", gina.subject());
        assertEquals(gina, only(service.links("default", "GINA")));
        // The source re-cases her: the same link is found and guarded, and a re-assert updates it in place.
        corp.spelling.put("Gina", "gINA");
        assertTrue(snapshots.refresh("default"));
        assertEquals(gina, only(service.links("default", "gina")));
        var recased = service.assertLink("default", "GINA", "gitlab", "808", "admin1");
        assertEquals("gINA", recased.subject());
        assertEquals(recased, only(service.links("default", "Gina")));
        corp.anchors.put("Gina", "Gina-2");
        assertTrue(snapshots.refresh("default"));
        assertEquals("suspended", only(service.links("default", "gina")).status());
        assertEquals("revoked", service.revoke("default", "gina", "gitlab", "admin1").status());
        assertEquals("revoked", only(service.links("default", "GINA")).status());

        // Revoked, the external ID can go to someone else.
        service.revoke("default", "alice", "gitlab", "admin1");
        assertEquals("bob", service.assertLink("default", "bob", "gitlab", "101", "admin1").subject());

        // Two administrators assert one external ID for two subjects at once: one link and one conflict.
        var concurrentAsserts = together(List.<Callable<Object>>of(
                () -> service.assertLink("default", "carol", "gitlab", "404", "admin1"),
                () -> service.assertLink("default", "dave", "gitlab", "404", "admin2")));
        assertEquals(1, successes(concurrentAsserts));
        assertEquals(1, concurrentAsserts.stream().filter(LinkConflictException.class::isInstance).count());
    }

    @Test
    void externalIdsAreCanonical() throws Exception {
        // The default form: no surrounding whitespace, no control characters, at most 255 characters.
        for (String refused : List.of(" 101", "101 ", "\t101", "1\u000001", "1\n01", "x".repeat(256),
                "x".repeat(64 * 1024))) {
            assertThrows(IllegalArgumentException.class,
                    () -> service.assertLink("default", "alice", "gitlab", refused, "admin1"));
            assertThrows(IllegalArgumentException.class,
                    () -> service.linkOAuth("default", "bob", service.anchor("default", "bob"), "gitlab", refused));
        }
        assertTrue(store.events("default").isEmpty());
        assertEquals("x".repeat(255),
                service.assertLink("default", "alice", "gitlab", "x".repeat(255), "admin1").externalId());

        // The stored ID is the provider's canonical form, so spellings of one account conflict.
        assertEquals("101", service.assertLink("default", "alice", "numbered", "0101", "admin1").externalId());
        assertEquals("101", store.find("default", "alice", "numbered").orElseThrow().externalId());
        assertThrows(LinkConflictException.class,
                () -> service.assertLink("default", "bob", "numbered", "101", "admin1"));
        assertThrows(LinkConflictException.class,
                () -> service.linkOAuth("default", "carol", service.anchor("default", "carol"), "numbered", "00101"));
        assertEquals("202", service.linkOAuth("default", "dave", service.anchor("default", "dave"), "numbered",
                "0202").externalId());
        // Owners keep their path: the person's subject as the directory spells it.
        assertEquals("alice", service.assertLink("default", "svc-build", "owner", "ALICE", "admin1").externalId());
        assertThrows(IllegalArgumentException.class,
                () -> service.assertLink("default", "svc-build", "owner", " alice", "admin1"));
    }

    @Test
    void unloadedRealmIsUnavailable() {
        corp.anchors.clear();
        // Scanning fails while anchors are missing, so the realm has no snapshot yet.
        assertThrows(ServiceUnavailableException.class,
                () -> service.assertLink("default", "alice", "gitlab", "101", "admin1"));
        assertThrows(ServiceUnavailableException.class, () -> service.links("default", "alice"));

        // A directory outage is not an anchor mismatch: the guard leaves links alone while there is no snapshot.
        var stored = store.put(new LinkRecord("default", "alice", "corp:alice-1", "gitlab", "101", "admin", "verified",
                NOW, "admin1", null), "admin1");
        var guard = new ReuseGuard(store, new DirectoryService(snapshots));
        assertSame(stored, guard.check("default", stored, Optional.empty()));
        assertEquals("verified", store.find("default", "alice", "gitlab").orElseThrow().status());
        assertEquals(0, eventCount("suspend"));
    }
}
