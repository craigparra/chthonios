package org.chthonios.user.resolve;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.chthonios.core.lang.ServiceUnavailableException;
import org.chthonios.core.model.user.Addresses;
import org.chthonios.core.model.user.GroupChannel;
import org.chthonios.core.model.user.GroupSelector;
import org.chthonios.core.model.user.ImTarget;
import org.chthonios.core.model.user.Recipient;
import org.chthonios.core.model.user.Refusal;
import org.chthonios.core.model.user.ResolveReply;
import org.chthonios.core.model.user.ResolveRequest;
import org.chthonios.core.model.user.TypePreference;
import org.chthonios.core.model.user.UserPreferences;
import org.chthonios.user.conf.DirectoryCatalog;
import org.chthonios.user.conf.LinkCatalog;
import org.chthonios.user.conf.ResolveSettings;
import org.chthonios.user.conf.UserDatabase;
import org.chthonios.user.conf.UserSettings;
import org.chthonios.user.directory.DirectoryMerger;
import org.chthonios.user.directory.DirectoryService;
import org.chthonios.user.directory.DirectorySnapshot;
import org.chthonios.user.directory.SnapshotCache;
import org.chthonios.user.directory.SnapshotStore;
import org.chthonios.user.link.GroupLinkService;
import org.chthonios.user.link.LinkService;
import org.chthonios.user.link.OwnerProvider;
import org.chthonios.user.link.ReuseGuard;
import org.chthonios.user.preference.PreferenceService;
import org.chthonios.user.profile.SectionLimiter;
import org.chthonios.user.spi.*;
import org.chthonios.user.spi.link.DeliveryAddress;
import org.chthonios.user.spi.link.LinkCandidate;
import org.chthonios.user.spi.link.LinkMethod;
import org.chthonios.user.spi.link.LinkProvider;
import org.chthonios.user.spi.link.LinkProviderFactory;
import org.chthonios.user.store.GroupLinkStore;
import org.chthonios.user.store.LinkRecord;
import org.chthonios.user.store.LinkStore;
import org.chthonios.user.store.PreferenceStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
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
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(OutputCaptureExtension.class)
class ResolveServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-18T02:34:56Z");
    private static final String TYPE = "deploy/failed";

    /**
     * A chat provider that addresses every account it is asked about, and matches carol by attribute; "slow" takes
     * longer than the limiter's timeout to address anyone.
     */
    private final class Provider implements LinkProvider {
        private final String name;
        Provider(String name) { this.name = name; }
        public String name() { return name; }
        public Set<LinkMethod> methods() { return Set.of(LinkMethod.ADMIN, LinkMethod.ATTRIBUTE); }
        public JsonNode summary(String externalId) { return JsonNodeFactory.instance.objectNode(); }

        @Override public List<LinkCandidate> match(SourcePrincipal principal) {
            return principal.subject().equals("carol")
                    ? List.of(new LinkCandidate("U-carol", JsonNodeFactory.instance.objectNode())) : List.of();
        }

        @Override public Optional<DeliveryAddress> address(String externalId) {
            addressCalls.incrementAndGet();
            if (name.equals("chat") && chatDelay > 0) {
                int now = chatRunning.incrementAndGet();
                chatPeak.accumulateAndGet(now, Math::max);
                try {
                    Thread.sleep(chatDelay);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    chatRunning.decrementAndGet();
                }
            }
            if (name.equals("slow")) {
                try {
                    Thread.sleep(5_000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            if (name.equals("broken")) throw new IllegalStateException("token for " + externalId);
            return Optional.of(new DeliveryAddress("im", name, "addr-" + externalId));
        }

        @Override public Optional<DeliveryAddress> channel(String target) {
            return target.startsWith("#") ? Optional.of(new DeliveryAddress("im", name, target)) : Optional.empty();
        }
    }

    private static final class NoCache implements SnapshotCache {
        public Optional<DirectorySnapshot> get(String realm) { return Optional.empty(); }
        public void put(String realm, DirectorySnapshot snapshot, Duration ttl) {}
    }

    private static SourcePrincipal person(String subject, String email, String mobile) {
        return new SourcePrincipal(subject, subject + "-1", PrincipalKind.PERSON, "Name of " + subject, email, null,
                null, null, null, null, null, mobile, null);
    }

    private final AtomicInteger addressCalls = new AtomicInteger();
    private final AtomicInteger chatRunning = new AtomicInteger();
    private final AtomicInteger chatPeak = new AtomicInteger();
    private volatile long chatDelay;
    private JdbcTemplate jdbc;
    private SnapshotStore snapshots;
    private LinkStore linkStore;
    private LinkService links;
    private GroupLinkService groupLinks;
    private PreferenceService preferences;
    private LinkCatalog catalog;
    private DirectoryService directory;
    private SectionLimiter limiter;
    private ResolveService service;

    @BeforeEach
    void setUp() throws Exception {
        var settings = new UserSettings(
                Map.of("default", new UserSettings.Realm(List.of("corp"), List.of("chat", "slow", "broken")),
                        "down", new UserSettings.Realm(List.of("gone"), List.of())),
                Map.of("corp", Map.of("type", "fake"), "gone", Map.of("type", "fake")),
                Map.of("chat", Map.of("type", "fake"), "slow", Map.of("type", "fake"),
                        "broken", Map.of("type", "fake")));
        DirectorySourceFactory sources = new DirectorySourceFactory() {
            public String type() { return "fake"; }
            public DirectorySource create(SourceConfiguration config) {
                return new DirectorySource() {
                    public String name() { return config.name(); }
                    public DirectoryScan scan(String realm) throws SourceUnavailableException {
                        if (config.name().equals("gone")) throw new SourceUnavailableException("Unavailable");
                        var principals = new ArrayList<SourcePrincipal>(List.of(
                                person("Alice", "alice@corp.test", "+61400000001"),
                                person("bob", "bob@corp.test", null),
                                person("carol", null, null),
                                person("dave", "dave@corp.test", null),
                                person("erin", null, null),
                                person("frank", null, "+61400000006"),
                                new SourcePrincipal("svc-build", "s-1", PrincipalKind.SERVICE, "Build", null, null,
                                        null, null, null, null, null, null, null)));
                        var huge = new HashSet<String>();
                        for (int i = 0; i < 501; i++) {
                            var subject = "p%03d".formatted(i);
                            principals.add(person(subject, null, null));
                            huge.add(subject);
                        }
                        return new DirectoryScan(principals, List.of(
                                new SourceGroup("team", null, Set.of("alice", "frank", "svc-build", "nobody")),
                                new SourceGroup("Builders", null, Set.of("frank", "bob")),
                                new SourceGroup("huge", null, huge),
                                new SourceGroup("all-staff", "all@corp.test", Set.of("alice", "bob")),
                                new SourceGroup("quiet", null, Set.of("alice"))));
                    }
                };
            }
        };
        LinkProviderFactory providers = new LinkProviderFactory() {
            public String type() { return "fake"; }
            public LinkProvider create(SourceConfiguration config) { return new Provider(config.name()); }
        };
        var clock = Clock.fixed(NOW, ZoneOffset.UTC);
        snapshots = new SnapshotStore(new DirectoryCatalog(settings, List.of(sources)),
                new DirectoryMerger(new SimpleMeterRegistry(), clock), new NoCache(), clock, Duration.ofMinutes(15));
        assertTrue(snapshots.refresh("default"));
        directory = new DirectoryService(snapshots);
        var ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        new UserDatabase().userFlyway(ds);
        jdbc = new JdbcTemplate(ds);
        linkStore = new LinkStore(jdbc, clock);
        catalog = new LinkCatalog(settings, List.of(providers), new OwnerProvider(directory));
        links = new LinkService(linkStore, catalog, directory, new ReuseGuard(linkStore, directory), clock);
        groupLinks = new GroupLinkService(new GroupLinkStore(jdbc), catalog, directory, clock);
        preferences = new PreferenceService(new PreferenceStore(jdbc, clock), directory);
        limiter = new SectionLimiter(8, Duration.ofMillis(300));
        service = service(new ResolveSettings(500, 2000));
    }

    @AfterEach
    void tearDown() {
        limiter.close();
        service.close();
    }

    private ResolveService service(ResolveSettings settings) {
        return new ResolveService(directory, links, groupLinks, preferences, catalog, limiter, settings);
    }

    private static long count(ResolveReply reply, String subject) {
        return reply.recipients().stream().filter(r -> r.subject().equals(subject)).count();
    }

    private static long countVia(ResolveReply reply, String via) {
        return reply.recipients().stream().filter(r -> r.via().equals(via)).count();
    }

    private static Recipient recipient(ResolveReply reply, String subject) {
        return reply.recipients().stream().filter(r -> r.subject().equals(subject)).findFirst().orElseThrow();
    }

    private static Addresses addresses(ResolveReply reply, String subject) {
        return recipient(reply, subject).addresses();
    }

    private static TypePreference preference(ResolveReply reply, String subject) {
        return recipient(reply, subject).preference();
    }

    private static Refusal refusal(ResolveReply reply, String name) {
        return reply.refused().stream().filter(r -> r.name().equals(name)).findFirst().orElseThrow();
    }

    private static List<GroupChannel> channelsOf(ResolveReply reply, String group) {
        return reply.channels().stream().filter(c -> c.group().equals(group)).toList();
    }

    private static List<String> transports(List<GroupChannel> channels) {
        return channels.stream().map(GroupChannel::transport).toList();
    }

    @Test void resolveUsersAndGroups(CapturedOutput output) throws Exception {
        links.assertLink("default", "alice", "chat", "alice-chat", "admin");
        links.assertLink("default", "bob", "chat", "bob-chat", "admin");
        links.suspend("default", "bob", "chat", "admin");
        links.assertLink("default", "erin", "chat", "erin-chat", "admin");
        links.assertLink("default", "erin", "slow", "erin-slow", "admin");
        links.assertLink("default", "erin", "broken", "erin-broken", "admin");
        // frank's link was verified under an earlier holder's anchor: the guard suspends it.
        linkStore.put(new LinkRecord("default", "frank", "corp:frank-0", "chat", "frank-chat", "admin", "verified",
                NOW, "admin", null), "admin");
        links.assertLink("default", "svc-build", "owner", "alice", "admin");
        groupLinks.assertChannel("default", "all-staff", "chat", "#staff", "admin");
        preferences.write("default", "dave", 0, new UserPreferences(Map.of("deploy/*", new TypePreference(null, true)), 0));
        preferences.write("default", "alice", 0, new UserPreferences(Map.of("build/*", new TypePreference(null, true)), 0));

        var reply = service.resolve("default", new ResolveRequest(
                List.of("alice", "svc-build", "nobody", "dave", "bob", "carol", "erin", "ALICE"),
                List.of(new GroupSelector("team", true), new GroupSelector("builders", true),
                        new GroupSelector("huge", true), new GroupSelector("all-staff", false),
                        new GroupSelector("quiet", false), new GroupSelector("ghosts", true),
                        new GroupSelector("ghosts-too", false)),
                TYPE));

        // Named directly and through a group: once, as named, with the directory's spelling.
        assertEquals(1, count(reply, "Alice"));
        assertEquals("user", recipient(reply, "Alice").via());
        assertEquals(List.of("user:Alice"), addresses(reply, "Alice").inbox());
        assertEquals(List.of("alice@corp.test"), addresses(reply, "Alice").mail());
        assertEquals(List.of("+61400000001"), addresses(reply, "Alice").sms());
        assertEquals(List.of(new ImTarget("chat", "addr-alice-chat")), addresses(reply, "Alice").im());
        // A member reached through two groups comes through the first one named; a service member or one the
        // snapshot lacks is skipped without a refusal.
        assertEquals("group:team", recipient(reply, "frank").via());
        assertEquals(List.of("+61400000006"), addresses(reply, "frank").sms());
        assertEquals(List.of(), addresses(reply, "frank").mail());
        assertTrue(addresses(reply, "frank").im().isEmpty());
        assertEquals("user", recipient(reply, "bob").via());
        assertEquals(1, countVia(reply, "group:team"));
        assertEquals(0, countVia(reply, "group:Builders"));
        assertEquals(0, count(reply, "nobody"));

        // Over the member limit: refused whole, none of its members added through it.
        assertEquals("too-many-members", refusal(reply, "huge").reason());
        assertEquals(0, countVia(reply, "group:huge"));

        // Unexpanded: its mail and its asserted channel; with neither, refused.
        assertEquals(List.of("mail", "im"), transports(channelsOf(reply, "all-staff")));
        assertEquals("#staff", channelsOf(reply, "all-staff").get(1).target());
        assertEquals("no-channel", refusal(reply, "quiet").reason());
        assertEquals(0, countVia(reply, "group:all-staff"));
        assertEquals("unknown", refusal(reply, "ghosts").reason());
        assertEquals("unknown", refusal(reply, "ghosts-too").reason());

        assertEquals("not-a-person", refusal(reply, "svc-build").reason());
        assertEquals("unknown", refusal(reply, "nobody").reason());
        assertEquals(6, reply.refused().size());

        // Suspended, unverified, timed-out and failing links give no address; the verified one does.
        assertTrue(addresses(reply, "bob").im().isEmpty());
        assertTrue(addresses(reply, "carol").im().isEmpty());
        assertEquals(List.of(new ImTarget("chat", "addr-erin-chat")), addresses(reply, "erin").im());
        // Every lookup answered (an address or a definite none) or none was needed: complete. A lookup that timed
        // out or threw: incomplete, so the caller knows an IM address may be missing.
        assertTrue(recipient(reply, "Alice").imComplete());
        assertTrue(recipient(reply, "bob").imComplete());
        assertTrue(recipient(reply, "carol").imComplete());
        assertFalse(recipient(reply, "erin").imComplete());

        // The preference for the type, opt-outs included: the choice is api-notify's.
        assertTrue(preference(reply, "dave").optOut());
        assertNull(preference(reply, "Alice"));
        assertEquals(List.of("Alice", "dave", "bob", "carol", "erin", "frank"),
                reply.recipients().stream().map(Recipient::subject).toList());
        assertEquals(NOW, reply.snapshotAt());
        assertFalse(reply.stale());

        // Without a type, no preference.
        var untyped = service.resolve("default", new ResolveRequest(List.of("dave"), null, null));
        assertNull(preference(untyped, "dave"));

        for (String secret : List.of("addr-", "alice-chat", "erin-broken", "@corp.test", "+614", "#staff")) {
            assertFalse(output.getAll().contains(secret), secret);
        }
    }

    @Test void limits() throws Exception {
        // More names than the request limit: refused before any work.
        var names = Collections.nCopies(1999, "alice");
        assertThrows(IllegalArgumentException.class, () -> service.resolve("down",
                new ResolveRequest(names, List.of(new GroupSelector("a", true), new GroupSelector("b", true)), null)));
        var full = service.resolve("default", new ResolveRequest(names, List.of(new GroupSelector("huge", true)), null));
        assertEquals(1, full.recipients().size());
        assertEquals(1, full.refused().size());

        // More distinct recipients than the limit: refused whole, before any address is looked up.
        links.assertLink("default", "alice", "chat", "alice-chat", "admin");
        addressCalls.set(0);
        var small = service(new ResolveSettings(500, 3));
        try {
            assertThrows(IllegalArgumentException.class, () -> small.resolve("default",
                    new ResolveRequest(List.of("alice", "dave"), List.of(new GroupSelector("builders", true)), null)));
            assertEquals(0, addressCalls.get());
            assertEquals(3, small.resolve("default", new ResolveRequest(List.of("alice", "BOB"),
                    List.of(new GroupSelector("builders", true)), null)).recipients().size());
        } finally {
            small.close();
        }

        // The member limit counts the group's members.
        var tight = service(new ResolveSettings(2, 2000));
        try {
            var reply = tight.resolve("default", new ResolveRequest(null,
                    List.of(new GroupSelector("builders", true), new GroupSelector("team", true)), null));
            assertEquals(List.of("bob", "frank"), reply.recipients().stream().map(Recipient::subject).sorted().toList());
            assertEquals("too-many-members", refusal(reply, "team").reason());
        } finally {
            tight.close();
        }
        assertThrows(IllegalArgumentException.class, () -> new ResolveSettings(0, 2000));
        assertThrows(IllegalArgumentException.class, () -> new ResolveSettings(500, 0));
    }

    @Test void refusedRequests() {
        assertThrows(ServiceUnavailableException.class,
                () -> service.resolve("down", new ResolveRequest(List.of("alice"), null, null)));
        assertThrows(IllegalArgumentException.class, () -> service.resolve("default", null));
        for (var request : List.of(new ResolveRequest(Arrays.asList("alice", null), null, null),
                new ResolveRequest(List.of(" "), null, null),
                new ResolveRequest(null, Arrays.asList((GroupSelector) null), null),
                new ResolveRequest(null, List.of(new GroupSelector(null, true)), null),
                // The same group twice, whatever its capitals or expansion.
                new ResolveRequest(null, List.of(new GroupSelector("team", true), new GroupSelector("TEAM", false)),
                        null))) {
            var failure = assertThrows(IllegalArgumentException.class, () -> service.resolve("default", request));
            assertFalse(failure.getMessage().contains("alice"));
        }
    }

    @Test void storeFailuresAreUnavailable(CapturedOutput output) throws Exception {
        links.assertLink("default", "alice", "chat", "alice-chat", "admin");
        var typed = new ResolveRequest(List.of("alice"), null, TYPE);
        var untyped = new ResolveRequest(List.of("alice"), null, null);

        jdbc.execute("drop table user_preferences");
        assertThrows(ServiceUnavailableException.class, () -> service.resolve("default", typed));
        assertEquals(1, service.resolve("default", untyped).recipients().size());

        jdbc.execute("drop table user_group_links");
        assertThrows(ServiceUnavailableException.class, () -> service.resolve("default",
                new ResolveRequest(null, List.of(new GroupSelector("all-staff", false)), null)));

        jdbc.execute("drop table user_link_events");
        jdbc.execute("drop table user_links");
        var failure = assertThrows(ServiceUnavailableException.class, () -> service.resolve("default", untyped));
        assertNull(failure.getMessage());
        assertNull(failure.getCause());
        for (String secret : List.of("alice", "user_links", "user_preferences", "SQL")) {
            assertFalse(output.getAll().contains(secret), secret);
        }
    }

    @Test void lookupsLeaveHalfTheLimiterToProfiles() throws Exception {
        for (var subject : List.of("alice", "bob", "carol", "dave", "erin", "frank")) {
            links.assertLink("default", subject, "chat", subject + "-chat", "admin");
        }
        var shared = new SectionLimiter(5, Duration.ofSeconds(5));
        var gated = new ResolveService(directory, links, groupLinks, preferences, catalog, shared,
                new ResolveSettings(500, 2000));
        try {
            chatDelay = 150;
            var reply = gated.resolve("default", new ResolveRequest(
                    List.of("alice", "bob", "carol", "dave", "erin", "frank"), null, null));
            assertEquals(6, reply.recipients().stream().filter(r -> !r.addresses().im().isEmpty()).count());
            assertEquals(3, chatPeak.get());
        } finally {
            chatDelay = 0;
            gated.close();
            shared.close();
        }
    }

    @Test void concurrentResolvesShareHalfTheLimiter() throws Exception {
        var subjects = List.of("alice", "bob", "carol", "dave", "erin", "frank");
        for (var subject : subjects) links.assertLink("default", subject, "chat", subject + "-chat", "admin");
        var shared = new SectionLimiter(6, Duration.ofSeconds(5));
        var gated = new ResolveService(directory, links, groupLinks, preferences, catalog, shared,
                new ResolveSettings(500, 2000));
        var pool = java.util.concurrent.Executors.newFixedThreadPool(3);
        try {
            chatDelay = 150;
            var start = new java.util.concurrent.CountDownLatch(1);
            var replies = new ArrayList<java.util.concurrent.Future<ResolveReply>>();
            for (int i = 0; i < 3; i++) {
                replies.add(pool.submit(() -> {
                    start.await();
                    return gated.resolve("default", new ResolveRequest(subjects, null, null));
                }));
            }
            start.countDown();
            for (var reply : replies) {
                var resolved = reply.get(30, java.util.concurrent.TimeUnit.SECONDS);
                assertTrue(resolved.recipients().stream().allMatch(Recipient::imComplete));
                assertEquals(6, resolved.recipients().stream().filter(r -> !r.addresses().im().isEmpty()).count());
            }
            // Three resolves at once still hold at most half the shared permits between them.
            assertEquals(3, chatPeak.get());
        } finally {
            chatDelay = 0;
            pool.shutdownNow();
            gated.close();
            shared.close();
        }
    }
}
