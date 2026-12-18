package org.chthonios.user.conf;

import org.chthonios.user.link.OwnerProvider;
import org.chthonios.user.spi.SourceConfiguration;
import org.chthonios.user.spi.link.*;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

class LinkCatalogTest {

    private record Fake(String name) implements LinkProvider {
        public Set<LinkMethod> methods() { return Set.of(LinkMethod.ATTRIBUTE); }
        public JsonNode summary(String externalId) { return JsonNodeFactory.instance.objectNode(); }
    }

    private static final class FakeFactory implements LinkProviderFactory {
        public String type() { return "fake"; }
        public LinkProvider create(SourceConfiguration config) {
            if ("bad".equals(config.settings().get("mode"))) throw new IllegalStateException("secret detail");
            return new Fake(config.name());
        }
    }

    private static final LinkProviderFactory FAKE = new FakeFactory();
    private static final OwnerProvider OWNER = new OwnerProvider(null);

    private static UserSettings settings(Map<String, List<String>> realms, Map<String, Map<String, Object>> links) {
        var selections = new TreeMap<String, UserSettings.Realm>();
        realms.forEach((realm, names) -> selections.put(realm, new UserSettings.Realm(List.of(), names)));
        return new UserSettings(selections, Map.of(), links);
    }

    private static LinkCatalog catalog(UserSettings settings) {
        return new LinkCatalog(settings, List.of(FAKE), OWNER);
    }

    private static List<String> names(List<LinkProvider> providers) {
        return providers.stream().map(LinkProvider::name).toList();
    }

    private void instanceNamedOwner() {
        catalog(settings(Map.of("default", List.of()), Map.of("owner", Map.of("type", "fake"))));
    }

    @Test
    void composeRealmLinks() {
        var catalog = catalog(settings(
                Map.of("default", List.of("work", "personal"), "partner", List.of()),
                Map.of("work", Map.of("type", "fake", "url", "https://work"), "personal", Map.of("type", "fake"))));
        assertEquals(List.of("owner", "work", "personal"), names(catalog.instances("default")));
        assertEquals(List.of("owner"), names(catalog.instances("partner")));
        assertSame(OWNER, catalog.instance("default", "owner").orElseThrow());
        assertEquals("work", catalog.instance("default", "work").orElseThrow().name());
        assertTrue(catalog.instance("partner", "work").isEmpty());
        assertThrows(IllegalArgumentException.class, () -> catalog.instances("nowhere"));
        assertEquals("Link instance 'owner' is built in",
                assertThrows(IllegalArgumentException.class, this::instanceNamedOwner).getMessage());
        assertEquals("Duplicate link provider type 'fake'", assertThrows(IllegalArgumentException.class,
                () -> new LinkCatalog(settings(Map.of(), Map.of()), List.of(FAKE, new FakeFactory()), OWNER))
                .getMessage());
    }

    @Test
    void rejectInvalidLinkConfiguration() {
        var links = Map.<String, Map<String, Object>>of("work", Map.of("type", "fake"));
        assertEquals("Realm 'default' lists unknown link 'ghost'", assertThrows(IllegalArgumentException.class,
                () -> catalog(settings(Map.of("default", List.of("ghost")), links))).getMessage());
        assertEquals("Realm 'default' lists link 'work' twice", assertThrows(IllegalArgumentException.class,
                () -> catalog(settings(Map.of("default", List.of("work", "work")), links))).getMessage());
        assertEquals("Realm 'default' lists unknown link 'owner'", assertThrows(IllegalArgumentException.class,
                () -> catalog(settings(Map.of("default", List.of("owner")), links))).getMessage());
        assertEquals("Unknown type 'nope' for link 'x'", assertThrows(IllegalArgumentException.class,
                () -> catalog(settings(Map.of(), Map.of("x", Map.of("type", "nope"))))).getMessage());
        assertEquals("Link instance 'directory' is a profile section", assertThrows(IllegalArgumentException.class,
                () -> catalog(settings(Map.of(), Map.of("directory", Map.of("type", "fake"))))).getMessage());
        var bad = assertThrows(IllegalArgumentException.class,
                () -> catalog(settings(Map.of(), Map.of("x", Map.of("type", "fake", "mode", "bad")))));
        assertEquals("Invalid configuration for link 'x' of type 'fake'", bad.getMessage());
        assertNull(bad.getCause());
    }
}
