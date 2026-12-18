package org.chthonios.user.preference;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.chthonios.core.model.user.ChannelChoice;
import org.chthonios.core.model.user.TypePreference;
import org.chthonios.core.model.user.UserPreferences;
import org.chthonios.user.conf.DirectoryCatalog;
import org.chthonios.user.conf.UserDatabase;
import org.chthonios.user.conf.UserSettings;
import org.chthonios.user.directory.DirectoryMerger;
import org.chthonios.user.directory.DirectoryService;
import org.chthonios.user.directory.DirectorySnapshot;
import org.chthonios.user.directory.SnapshotCache;
import org.chthonios.user.directory.SnapshotStore;
import org.chthonios.user.spi.*;
import org.chthonios.user.store.PreferenceStore;
import org.chthonios.user.store.VersionConflictException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.*;

class PreferenceServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-18T02:34:56Z");

    private static final class NoCache implements SnapshotCache {
        public Optional<DirectorySnapshot> get(String realm) { return Optional.empty(); }
        public void put(String realm, DirectorySnapshot snapshot, Duration ttl) {}
    }

    private static final class Source implements DirectorySource {
        final Map<String, String> anchors = new ConcurrentHashMap<>(Map.of("alice", "alice-1", "bob", "bob-1"));

        public String name() { return "corp"; }

        public DirectoryScan scan(String realm) {
            var principals = new ArrayList<SourcePrincipal>();
            anchors.forEach((subject, anchor) -> principals.add(new SourcePrincipal(subject, anchor,
                    PrincipalKind.PERSON, "Name of " + subject, subject + "@corp.test", "Engineer", "Engineering",
                    null, null, null, null, null, null)));
            return new DirectoryScan(principals, List.of());
        }
    }

    private final Source corp = new Source();
    private SnapshotStore snapshots;
    private PreferenceService service;

    @BeforeEach
    void setUp() throws Exception {
        var settings = new UserSettings(Map.of("default", new UserSettings.Realm(List.of("corp"), List.of())),
                Map.of("corp", Map.of("type", "fake")), Map.of());
        DirectorySourceFactory sources = new DirectorySourceFactory() {
            public String type() { return "fake"; }
            public DirectorySource create(SourceConfiguration config) { return corp; }
        };
        var clock = Clock.fixed(NOW, ZoneOffset.UTC);
        snapshots = new SnapshotStore(new DirectoryCatalog(settings, List.of(sources)),
                new DirectoryMerger(new SimpleMeterRegistry(), clock), new NoCache(), clock, Duration.ofMinutes(15));
        var ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        new UserDatabase().userFlyway(ds);
        service = new PreferenceService(new PreferenceStore(new JdbcTemplate(ds), clock),
                new DirectoryService(snapshots));
        assertTrue(snapshots.refresh("default"));
    }

    private void reanchor(String subject) {
        corp.anchors.put(subject, subject + "-2");
        assertTrue(snapshots.refresh("default"));
    }

    private static TypePreference optOut() { return new TypePreference(List.of(), true); }

    private static UserPreferences prefs(Map<String, TypePreference> types) { return new UserPreferences(types, 0); }

    @Test
    void anchorResetsAndValidation() throws Exception {
        var types = new LinkedHashMap<String, TypePreference>();
        types.put("deploy/*", new TypePreference(List.of(new ChannelChoice("im", "slack-corp"),
                new ChannelChoice("mail", null)), false));
        types.put("deploy/failed", new TypePreference(List.of(new ChannelChoice("im", null)), false));
        types.put("build/done", optOut());
        var written = service.write("default", "alice", 0, prefs(types));
        assertEquals(1, written.version());
        assertEquals(written, service.read("default", "alice"));
        assertEquals(1, service.read("default", "ALICE").version());

        var p = service.read("default", "alice");
        assertEquals("im", service.forType(p, "deploy/failed").orElseThrow().channels().getFirst().transport());
        assertNull(service.forType(p, "deploy/failed").orElseThrow().channels().getFirst().provider());
        assertEquals(2, service.forType(p, "deploy/started").orElseThrow().channels().size());
        assertEquals(List.of(), service.forType(p, "build/done").orElseThrow().channels());
        assertTrue(service.forType(p, "build/done").orElseThrow().optOut());
        assertTrue(service.forType(p, "other/thing").isEmpty());

        // Version 0 over an existing document, or a stale version, conflicts.
        assertThrows(VersionConflictException.class, () -> service.write("default", "alice", 0, prefs(types)));
        assertEquals(2, service.write("default", "alice", 1, prefs(types)).version());
        assertThrows(VersionConflictException.class, () -> service.write("default", "alice", 1, prefs(types)));

        // Another person's directory entry reusing the name starts from defaults and may replace the old document.
        reanchor("alice");
        assertTrue(service.read("default", "alice").types().isEmpty());
        assertEquals(0, service.read("default", "alice").version());
        // The new holder starts from version 0; its first write continues the stored versions so none repeats.
        assertEquals(3, service.write("default", "alice", 0, prefs(Map.of("x/y", optOut()))).version());

        // Reset empties the document at the next version; the principal then reads defaults at that version.
        var reset = service.reset("default", "alice");
        assertEquals(new UserPreferences(Map.of(), 4), reset);
        assertEquals(reset, service.read("default", "alice"));
        assertTrue(service.forType(reset, "x/y").isEmpty());
        assertThrows(VersionConflictException.class, () -> service.write("default", "alice", 0, prefs(types)));
        assertThrows(VersionConflictException.class, () -> service.write("default", "alice", 3, prefs(types)));
        assertEquals(5, service.reset("default", "alice").version());
        assertEquals(6, service.write("default", "alice", 5, prefs(types)).version());
        // Nothing stored: reset leaves defaults at version 0.
        assertEquals(new UserPreferences(Map.of(), 0), service.reset("default", "bob"));

        // Unknown principals read defaults, and cannot write or reset.
        assertEquals(0, service.read("default", "nobody").version());
        assertThrows(NoSuchElementException.class, () -> service.write("default", "nobody", 0, prefs(Map.of())));
        assertThrows(NoSuchElementException.class, () -> service.reset("default", "nobody"));

        // Validation.
        var tooMany = new LinkedHashMap<String, TypePreference>();
        for (int i = 0; i < 65; i++) tooMany.put("svc/t" + i, optOut());
        assertBad(prefs(tooMany));
        var sixtyFour = new LinkedHashMap<>(tooMany);
        sixtyFour.remove("svc/t64");
        assertEquals(1, service.write("default", "bob", 0, prefs(sixtyFour)).version());

        var nine = new ArrayList<ChannelChoice>();
        for (int i = 0; i < 9; i++) nine.add(new ChannelChoice("im", "p" + i));
        assertBad(prefs(Map.of("a/b", new TypePreference(nine, false))));
        assertBad(one("a/b", new ChannelChoice("Mail", null)));
        assertBad(one("a/b", new ChannelChoice("", null)));
        assertBad(one("a/b", new ChannelChoice(null, null)));
        assertBad(one("a/b", new ChannelChoice("mail", "Bad_Provider")));
        assertBad(one("a/b", new ChannelChoice("mail", "")));
        assertBad(one("a/b", new ChannelChoice("a".repeat(64), null)));
        assertBad(prefs(Map.of("deploy/*/x", optOut())));
        assertBad(prefs(Map.of("deploy", optOut())));
        assertBad(prefs(Map.of("*/failed", optOut())));
        assertBad(prefs(Map.of("Deploy/failed", optOut())));
        assertBad(prefs(Map.of("deploy/", optOut())));
        assertBad(prefs(Map.of("a/b", new TypePreference(List.of(new ChannelChoice("im", "x"),
                new ChannelChoice("im", "x")), false))));
        assertBad(prefs(Map.of("a/b", new TypePreference(List.of(new ChannelChoice("mail", null),
                new ChannelChoice("mail", null)), false))));
        assertBad(null);
        // Rejected writes stored nothing, and a message never echoes the input.
        assertEquals(1, service.read("default", "bob").version());
        var secret = assertThrows(IllegalArgumentException.class,
                () -> service.write("default", "alice", 0, one("a/b", new ChannelChoice("SECRET-value", null))));
        assertFalse(secret.getMessage().contains("SECRET"));
    }

    private static UserPreferences one(String type, ChannelChoice channel) {
        return prefs(Map.of(type, new TypePreference(List.of(channel), false)));
    }

    private void assertBad(UserPreferences bad) {
        assertThrows(IllegalArgumentException.class, () -> service.write("default", "alice", 0, bad));
    }
}
