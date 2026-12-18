package org.chthonios.user.conf;

import org.chthonios.user.spi.*;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DirectoryCatalogTest {

    private static final List<String> CREATED = new ArrayList<>();

    private record Fake(String name) implements DirectorySource {
        public DirectoryScan scan(String realm) { return new DirectoryScan(List.of(), List.of()); }
    }

    private static final class FakeFactory implements DirectorySourceFactory {
        public String type() { return "fake"; }
        public DirectorySource create(SourceConfiguration config) {
            if ("bad".equals(config.settings().get("mode"))) throw new IllegalStateException("secret detail");
            CREATED.add(config.name());
            return new Fake(config.name());
        }
    }

    private static final DirectorySourceFactory FAKE = new FakeFactory();

    private static UserSettings settings(Map<String, List<String>> realms, Map<String, Map<String, Object>> instances) {
        var selections = new java.util.TreeMap<String, UserSettings.Realm>();
        realms.forEach((realm, names) -> selections.put(realm, new UserSettings.Realm(names)));
        return new UserSettings(selections, instances);
    }

    private static DirectoryCatalog catalog() {
        CREATED.clear();
        return new DirectoryCatalog(settings(
                Map.of("default", List.of("corp", "guests"), "partner", List.of("guests"), "empty", List.of()),
                Map.of("corp", Map.of("type", "fake", "url", "ldap://corp"), "guests", Map.of("type", "fake"))),
                List.of(FAKE));
    }

    private static List<String> names(List<DirectorySource> sources) {
        return sources.stream().map(DirectorySource::name).toList();
    }

    private void unknownInstance() {
        new DirectoryCatalog(settings(Map.of("default", List.of("corp", "ghost")),
                Map.of("corp", Map.of("type", "fake"))), List.of(FAKE));
    }

    private void duplicateType() {
        new DirectoryCatalog(settings(Map.of(), Map.of()), List.of(FAKE, new FakeFactory()));
    }

    @Test
    void composeRealmSources() {
        var catalog = catalog();
        var created = List.copyOf(CREATED);
        assertEquals(List.of("corp", "guests"), names(catalog.sources("default")));
        assertEquals(List.of("guests"), names(catalog.sources("partner")));
        assertEquals("Realm 'default' lists unknown directory 'ghost'",
                assertThrows(IllegalArgumentException.class, this::unknownInstance).getMessage());
        assertEquals("Duplicate directory source type 'fake'",
                assertThrows(IllegalArgumentException.class, this::duplicateType).getMessage());
        assertTrue(catalog.sources("empty").isEmpty());
        assertThrows(IllegalArgumentException.class, () -> catalog.sources("nowhere"));
        assertEquals(List.of("default", "empty", "partner"), catalog.realms());
        // Each instance is created once and shared across realms.
        assertEquals(List.of("corp", "guests"), created);
        assertSame(catalog.sources("default").get(1), catalog.sources("partner").get(0));
    }

    @Test
    void rejectInvalidConfiguration() {
        // An instance with no type and no factory of that name.
        assertEquals("Unknown type 'guests' for directory 'guests'", assertThrows(IllegalArgumentException.class,
                () -> new DirectoryCatalog(settings(Map.of(), Map.of("guests", Map.of("url", "x"))), List.of(FAKE)))
                .getMessage());
        // An unknown type.
        assertEquals("Unknown type 'other' for directory 'corp'", assertThrows(IllegalArgumentException.class,
                () -> new DirectoryCatalog(settings(Map.of(), Map.of("corp", Map.of("type", "other"))), List.of(FAKE)))
                .getMessage());
        // A listed source twice in one realm.
        assertEquals("Realm 'default' lists directory 'corp' twice", assertThrows(IllegalArgumentException.class,
                () -> new DirectoryCatalog(settings(Map.of("default", List.of("corp", "corp")),
                        Map.of("corp", Map.of("type", "fake"))), List.of(FAKE))).getMessage());
        // A name that is not a logical name is not repeated.
        assertEquals("Realm lists unknown directory", assertThrows(IllegalArgumentException.class,
                () -> new DirectoryCatalog(settings(Map.of("Bad Realm", List.of("Bad\nName")),
                        Map.of()), List.of(FAKE))).getMessage());
        // A non-scalar setting.
        assertEquals("Invalid setting 'nested' for directory 'corp'", assertThrows(IllegalArgumentException.class,
                () -> new DirectoryCatalog(settings(Map.of(), Map.of("corp", Map.of("type", "fake", "nested",
                        Map.of()))), List.of(FAKE))).getMessage());
        // A factory failure is reported without its cause.
        var failure = assertThrows(IllegalArgumentException.class, () -> new DirectoryCatalog(
                settings(Map.of(), Map.of("corp", Map.of("type", "fake", "mode", "bad"))), List.of(FAKE)));
        assertNull(failure.getCause());
        assertFalse(failure.getMessage().contains("secret"));
        assertEquals("Invalid configuration for directory 'corp' of type 'fake'", failure.getMessage());
    }

    @Test
    void omitTypeWhenInstanceIsNamedForIt() {
        var catalog = new DirectoryCatalog(settings(Map.of("default", List.of("fake")), Map.of("fake", Map.of())),
                List.of(FAKE));
        assertEquals(List.of("fake"), names(catalog.sources("default")));
    }

    @Test
    void bindPropertiesAndDiscoverFactories() {
        new ApplicationContextRunner().withUserConfiguration(DirectoryCatalog.class)
                .withBean(DirectorySourceFactory.class, () -> FAKE)
                .withPropertyValues(
                        "chthonios.service.user.realms.default.directory[0]=corp",
                        "chthonios.service.user.realms.default.directory[1]=guests",
                        "chthonios.service.user.realms.partner.directory[0]=guests",
                        "chthonios.service.user.directory.corp.type=fake",
                        "chthonios.service.user.directory.corp.url=ldap://corp",
                        "chthonios.service.user.directory.guests.type=fake")
                .run(context -> {
                    var catalog = context.getBean(DirectoryCatalog.class);
                    assertEquals(List.of("corp", "guests"), names(catalog.sources("default")));
                    assertEquals(List.of("guests"), names(catalog.sources("partner")));
                });
    }

    @Test
    void copyPayloadsDefensively() {
        var members = new java.util.HashSet<>(List.of("a"));
        var group = new SourceGroup("g", null, members);
        members.add("b");
        assertEquals(java.util.Set.of("a"), group.members());
        var settings = new java.util.HashMap<>(Map.of("k", "v"));
        var config = new SourceConfiguration("x", settings);
        settings.put("z", "1");
        assertEquals(Map.of("k", "v"), config.settings());
        var principals = new ArrayList<SourcePrincipal>();
        var scan = new DirectoryScan(principals, List.of());
        principals.add(null);
        assertTrue(scan.principals().isEmpty());
    }
}
