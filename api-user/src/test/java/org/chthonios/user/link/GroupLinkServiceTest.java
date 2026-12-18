package org.chthonios.user.link;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.chthonios.core.lang.ServiceUnavailableException;
import org.chthonios.core.model.user.GroupChannel;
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
import org.chthonios.user.spi.link.DeliveryAddress;
import org.chthonios.user.spi.link.LinkMethod;
import org.chthonios.user.spi.link.LinkProvider;
import org.chthonios.user.spi.link.LinkProviderFactory;
import org.chthonios.user.store.GroupLinkStore;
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
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(OutputCaptureExtension.class)
class GroupLinkServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-18T02:34:56Z");

    /** Offers a channel for targets that start with a hash, as a chat provider would. */
    private record Provider(String name) implements LinkProvider {
        public Set<LinkMethod> methods() { return Set.of(LinkMethod.ADMIN); }
        public JsonNode summary(String externalId) { return JsonNodeFactory.instance.objectNode(); }

        @Override public Optional<DeliveryAddress> channel(String target) {
            if (name.equals("broken")) throw new IllegalStateException("cannot read " + target);
            return name.equals("chat") && target.startsWith("#")
                    ? Optional.of(new DeliveryAddress("im", name, target)) : Optional.empty();
        }
    }

    private GroupLinkStore store;
    private GroupLinkService service;
    private SnapshotStore snapshots;
    private LinkCatalog catalog;
    private DirectoryService directory;

    @BeforeEach
    void setUp() throws Exception {
        var settings = new UserSettings(
                Map.of("default", new UserSettings.Realm(List.of("corp"), List.of("chat", "plain", "broken"))),
                Map.of("corp", Map.of("type", "fake")),
                Map.of("chat", Map.of("type", "fake"), "plain", Map.of("type", "fake"),
                        "broken", Map.of("type", "fake")));
        DirectorySourceFactory sources = new DirectorySourceFactory() {
            public String type() { return "fake"; }
            public DirectorySource create(SourceConfiguration config) {
                return new DirectorySource() {
                    public String name() { return config.name(); }
                    public DirectoryScan scan(String realm) {
                        var alice = new SourcePrincipal("alice", "a-1", PrincipalKind.PERSON, "Alice", null, null, null,
                                null, null, null, null, null, null);
                        return new DirectoryScan(List.of(alice), List.of(
                                new SourceGroup("all-staff", "all@corp.test", Set.of("alice")),
                                new SourceGroup("Ops", null, Set.of("alice"))));
                    }
                };
            }
        };
        LinkProviderFactory providers = new LinkProviderFactory() {
            public String type() { return "fake"; }
            public LinkProvider create(SourceConfiguration config) { return new Provider(config.name()); }
        };
        var clock = Clock.fixed(NOW, ZoneOffset.UTC);
        SnapshotCache none = new SnapshotCache() {
            public Optional<DirectorySnapshot> get(String realm) { return Optional.empty(); }
            public void put(String realm, DirectorySnapshot snapshot, Duration ttl) {}
        };
        snapshots = new SnapshotStore(new DirectoryCatalog(settings, List.of(sources)),
                new DirectoryMerger(new SimpleMeterRegistry(), clock), none, clock, Duration.ofMinutes(15));
        directory = new DirectoryService(snapshots);
        var ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        new UserDatabase().userFlyway(ds);
        store = new GroupLinkStore(new JdbcTemplate(ds));
        catalog = new LinkCatalog(settings, List.of(providers), new OwnerProvider(directory));
        service = new GroupLinkService(store, catalog, directory, clock);
    }

    @Test void adminAssertedChannels() throws Exception {
        // The group's mail is its implicit channel, listed first; a group with none has none.
        assertEquals(List.of(new GroupChannel("all-staff", "mail", null, "all@corp.test")),
                service.channels("default", "all-staff"));
        assertEquals(List.of(), service.channels("default", "Ops"));

        var record = service.assertChannel("default", "all-staff", "chat", "#staff", "client:linker");
        assertEquals("client:linker", record.assertedBy());
        assertEquals(NOW, record.assertedAt());
        assertEquals(List.of(new GroupChannel("all-staff", "mail", null, "all@corp.test"),
                new GroupChannel("all-staff", "im", "chat", "#staff")), service.channels("default", "ALL-staff"));
        // Asserting again replaces the target; the group's capitals follow the directory.
        service.assertChannel("default", "ALL-STAFF", "chat", "#everyone", "client:linker");
        assertEquals("#everyone", service.channels("default", "all-staff").get(1).target());
        assertEquals(1, store.find("default", "all-staff").size());
        assertEquals("Ops", service.assertChannel("default", "ops", "chat", "#ops", "x").group());
        assertEquals(List.of(new GroupChannel("Ops", "im", "chat", "#ops")), service.channels("default", "Ops"));

        // An unknown group or instance is not found; a group the snapshot lacks has no channels.
        assertThrows(NoSuchElementException.class,
                () -> service.assertChannel("default", "ghosts", "chat", "#x", "x"));
        assertThrows(NoSuchElementException.class,
                () -> service.assertChannel("default", "all-staff", "jira", "#x", "x"));
        assertEquals(List.of(), service.channels("default", "ghosts"));

        // An instance that offers no address for the target is refused, and so is any target the rules refuse.
        assertThrows(IllegalArgumentException.class,
                () -> service.assertChannel("default", "all-staff", "plain", "#x", "x"));
        assertThrows(IllegalArgumentException.class,
                () -> service.assertChannel("default", "all-staff", "owner", "#x", "x"));
        assertThrows(IllegalArgumentException.class,
                () -> service.assertChannel("default", "all-staff", "chat", "plain-text", "x"));
        for (String invalid : new String[]{null, "", " ", " #x", "#x ", "#x\n", "#" + "x".repeat(255)}) {
            var failure = assertThrows(IllegalArgumentException.class,
                    () -> service.assertChannel("default", "all-staff", "chat", invalid, "x"));
            assertFalse(String.valueOf(failure.getMessage()).contains("#x"));
        }
        assertThrows(IllegalArgumentException.class,
                () -> service.assertChannel("default", "all-staff", "chat", "#x", " "));

        // Remove: a missing link is not found, and a removed one is gone.
        assertThrows(NoSuchElementException.class, () -> service.remove("default", "all-staff", "plain", "x"));
        service.remove("default", "ALL-staff", "chat", "x");
        assertEquals(1, service.channels("default", "all-staff").size());
        assertThrows(NoSuchElementException.class, () -> service.remove("default", "all-staff", "chat", "x"));
    }

    @Test void staleLinksAreSkipped() throws Exception {
        service.assertChannel("default", "all-staff", "chat", "#staff", "x");
        // A stored link whose instance has left the catalog, or whose target the provider now refuses, is skipped.
        store.put(new org.chthonios.user.store.GroupLinkRecord("default", "all-staff", "gone", "#old", "x", NOW));
        store.put(new org.chthonios.user.store.GroupLinkRecord("default", "all-staff", "plain", "#old", "x", NOW));
        assertEquals(List.of("mail", "im"), service.channels("default", "all-staff").stream()
                .map(GroupChannel::transport).toList());
        assertEquals(3, store.find("default", "all-staff").size());
    }

    @Test void aFailingProviderSkipsOnlyItsChannel(CapturedOutput output) throws Exception {
        service.assertChannel("default", "all-staff", "chat", "#staff", "x");
        store.put(new org.chthonios.user.store.GroupLinkRecord("default", "all-staff", "broken", "#secret-room", "x",
                NOW));
        assertEquals(List.of(new GroupChannel("all-staff", "mail", null, "all@corp.test"),
                new GroupChannel("all-staff", "im", "chat", "#staff")), service.channels("default", "all-staff"));
        // A fixed-text warning names the instance, never the target or the provider's message.
        assertTrue(output.getAll().contains("broken"), output.getAll());
        assertFalse(output.getAll().contains("#secret-room"));
        assertFalse(output.getAll().contains("cannot read"));
    }
}
