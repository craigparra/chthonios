package org.chthonios.notify.types;

import org.chthonios.core.model.notify.TypeDefinition;
import org.chthonios.core.model.user.ChannelChoice;
import org.chthonios.notify.conf.NotifyDatabase;
import org.chthonios.notify.conf.NotifySettings;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class TypeCatalogTest {
    private static final Instant NOW = Instant.parse("2026-12-18T02:34:56Z");

    @Test
    void configuredAndOverridden() throws Exception {
        verifyCatalog(new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1"));
    }

    @Test
    void boundFromProperties() {
        var source = new MapConfigurationPropertySource(Map.of(
                "chthonios.service.notify.realms.default.types[deploy/failed].defaults.critical", "im:slack-ops,sms",
                "chthonios.service.notify.realms.default.types[deploy/failed].floors.critical", "sms,im"));
        var bound = new Binder(source).bind("chthonios.service.notify", NotifySettings.class).get();
        var type = bound.realms().get("default").types().get("deploy/failed");
        assertEquals(List.of("im:slack-ops", "sms"), type.defaults().get("critical"));
        assertEquals(Set.of("sms", "im"), type.floors().get("critical"));
    }

    static TypeDefinition withSeverity(String severity) {
        return new TypeDefinition(Map.of(severity, List.of("mail")), Map.of());
    }

    private static TypeDefinition def(Map<String, List<String>> defaults, Map<String, Set<String>> floors) {
        return new TypeDefinition(defaults, floors);
    }

    static void verifyCatalog(DataSource ds) throws Exception {
        new NotifyDatabase().notifyFlyway(ds);
        var jdbc = new JdbcTemplate(ds);
        var configured = def(
                Map.of("info", List.of("inbox"), "critical", List.of("im:slack-ops", "sms", "mail")),
                Map.of("critical", Set.of("sms", "im")));
        var settings = new NotifySettings(Map.of("default",
                new NotifySettings.Realm(Map.of("deploy/failed", configured))));
        var catalog = new TypeCatalog(settings, jdbc, Clock.fixed(NOW, ZoneOffset.UTC));

        // Configured type: floors and defaults, with channels split into transport and provider.
        var policy = catalog.find("default", "deploy/failed").orElseThrow();
        assertEquals(Set.of("sms", "im"), policy.floor("critical"));
        assertEquals(Set.of(), policy.floor("info"));
        assertEquals(List.of(new ChannelChoice("im", "slack-ops"), new ChannelChoice("sms", null),
                new ChannelChoice("mail", null)), policy.defaults("critical"));
        assertEquals(List.of(new ChannelChoice("inbox", null)), policy.defaults("info"));
        assertEquals(List.of(), policy.defaults("warning"));
        assertThrows(IllegalArgumentException.class, () -> policy.defaults("sev1"));
        assertThrows(IllegalArgumentException.class, () -> policy.floor("sev1"));
        // Realms are confined; unknown types are absent.
        assertTrue(catalog.find("partner", "deploy/failed").isEmpty());
        assertTrue(catalog.find("default", "deploy/other").isEmpty());
        assertEquals(Map.of("deploy/failed", configured), catalog.list("default"));
        assertEquals(Map.of(), catalog.list("partner"));

        // Override replaces the whole type for that realm only.
        var replacement = def(Map.of("warning", List.of("mail:smtp-main")), Map.of("warning", Set.of("mail")));
        catalog.override("default", "deploy/failed", replacement, "admin");
        assertEquals(Set.of(), catalog.find("default", "deploy/failed").orElseThrow().floor("critical"));
        assertEquals(Set.of("mail"), catalog.find("default", "deploy/failed").orElseThrow().floor("warning"));
        assertEquals(Map.of("deploy/failed", replacement), catalog.list("default"));
        assertEquals("admin", jdbc.queryForObject(
                "select updated_by from notify_type_overrides where realm = 'default' and type = 'deploy/failed'",
                String.class));
        // Replacing again keeps one row and records the new actor.
        catalog.override("default", "deploy/failed", replacement, "other-admin");
        assertEquals(1, jdbc.queryForObject("select count(*) from notify_type_overrides", Integer.class));
        assertEquals("other-admin", jdbc.queryForObject("select updated_by from notify_type_overrides", String.class));

        // An override may add a type absent from configuration, in its own realm only.
        catalog.override("partner", "billing/overdue", replacement, "admin");
        assertTrue(catalog.find("partner", "billing/overdue").isPresent());
        assertTrue(catalog.find("default", "billing/overdue").isEmpty());
        assertTrue(catalog.find("partner", "deploy/failed").isEmpty());
        assertEquals(Set.of("billing/overdue"), catalog.list("partner").keySet());

        // Clearing restores the configured type; clearing again, or a type with no override, reports false.
        assertTrue(catalog.clear("default", "deploy/failed"));
        assertFalse(catalog.clear("default", "deploy/failed"));
        assertFalse(catalog.clear("default", "deploy/never"));
        assertEquals(Set.of("sms", "im"), catalog.find("default", "deploy/failed").orElseThrow().floor("critical"));
        assertTrue(catalog.clear("partner", "billing/overdue"));
        assertTrue(catalog.find("partner", "billing/overdue").isEmpty());

        // Eight default channels are allowed.
        catalog.override("partner", "billing/ok", def(Map.of("info", List.of("mail:a", "mail:b", "mail:c", "mail:d",
                "mail:e", "mail:f", "mail:g", "mail:h")), Map.of()), "admin");
        assertTrue(catalog.clear("partner", "billing/ok"));

        // Rejected definitions leave nothing behind, and the messages never echo the input.
        record Bad(String realm, String type, TypeDefinition definition, String actor) {}
        for (var bad : List.of(
                new Bad("default", "deploy/failed", withSeverity("sev1"), "admin"),
                new Bad("default", "deploy/failed", def(Map.of(), Map.of("sev1", Set.of("sms"))), "admin"),
                new Bad("default", "deploy/failed", def(Map.of(), Map.of("critical", Set.of("pager"))), "admin"),
                new Bad("default", "deploy/failed", def(Map.of("critical", List.of("pager")), Map.of()), "admin"),
                new Bad("default", "deploy/failed", def(Map.of("critical", List.of("mail", "mail")), Map.of()), "admin"),
                new Bad("default", "deploy/failed", def(Map.of("critical", List.of("mail:a", "mail:b", "mail:a")), Map.of()), "admin"),
                new Bad("default", "deploy/failed", def(Map.of("critical", List.of("mail:Bad_Provider")), Map.of()), "admin"),
                new Bad("default", "deploy/failed", def(Map.of("critical", List.of("mail:")), Map.of()), "admin"),
                new Bad("default", "deploy/failed", def(Map.of("critical", List.of("mail:a:b")), Map.of()), "admin"),
                new Bad("default", "deploy/failed", def(Map.of("critical", List.of("mail:a", "mail:b", "mail:c", "mail:d", "mail:e", "mail:f", "mail:g", "mail:h", "mail:i")), Map.of()), "admin"),
                new Bad("default", "deploy/*", configured, "admin"),
                new Bad("default", "deploy", configured, "admin"),
                new Bad("default", "Deploy/failed", configured, "admin"),
                new Bad("default", "deploy/failed/x", configured, "admin"),
                new Bad("default", "deploy/failed", configured, " "),
                new Bad("default", "deploy/failed", null, "admin"),
                new Bad("", "deploy/failed", configured, "admin"))) {
            var thrown = assertThrows(IllegalArgumentException.class,
                    () -> catalog.override(bad.realm(), bad.type(), bad.definition(), bad.actor()), bad.toString());
            assertFalse(String.valueOf(thrown.getMessage()).contains("sev1"));
            assertFalse(String.valueOf(thrown.getMessage()).contains("pager"));
        }
        assertEquals(0, jdbc.queryForObject("select count(*) from notify_type_overrides", Integer.class));
        assertEquals(Map.of("deploy/failed", configured), catalog.list("default"));

        // Configuration is validated at startup with the same rules.
        assertThrows(IllegalArgumentException.class, () -> new TypeCatalog(new NotifySettings(Map.of("default",
                new NotifySettings.Realm(Map.of("deploy/failed", withSeverity("sev1"))))), jdbc, Clock.systemUTC()));
        assertThrows(IllegalArgumentException.class, () -> new TypeCatalog(new NotifySettings(Map.of("default",
                new NotifySettings.Realm(Map.of("deploy/*", configured)))), jdbc, Clock.systemUTC()));
    }
}
