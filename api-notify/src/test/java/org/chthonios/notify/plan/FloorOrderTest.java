package org.chthonios.notify.plan;

import org.chthonios.core.model.notify.TypeDefinition;
import org.chthonios.core.model.user.*;
import org.chthonios.notify.conf.NotifyDatabase;
import org.chthonios.notify.conf.NotifySettings;
import org.chthonios.notify.types.TypeCatalog;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The floor's order must survive binding, storage and the catalog, since the planner appends floor channels in it. */
class FloorOrderTest {
    private static final Recipient ALICE = new Recipient("alice", "user",
            new Addresses(List.of("a@example.org"), List.of("+61400000000"), List.of(new ImTarget("slack-ops", "U1")), List.of()),
            new TypePreference(List.of(new ChannelChoice("mail", null)), false), true);

    private static List<String> planned(TypeCatalog catalog) {
        var policy = catalog.find("default", "deploy/failed").orElseThrow();
        var reply = new ResolveReply(List.of(ALICE), List.of(), List.of(), Instant.EPOCH, false);
        return ChannelPlanner.plan(policy, "critical", reply).get(0).channels().stream().map(PlannedChannel::transport).toList();
    }

    private static NotifySettings bound(String floor) {
        var source = new MapConfigurationPropertySource(Map.of(
                "chthonios.service.notify.realms.default.types[deploy/failed].defaults.critical", "mail",
                "chthonios.service.notify.realms.default.types[deploy/failed].floors.critical", floor));
        return new Binder(source).bind("chthonios.service.notify", NotifySettings.class).get();
    }

    @Test
    void floorOrderSurvivesEveryPath() throws Exception {
        var jdbc = new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1"));
        new NotifyDatabase().notifyFlyway(jdbc.getDataSource());
        for (var order : List.of(List.of("sms", "im"), List.of("im", "sms"))) {
            var expected = List.of("mail", order.get(0), order.get(1));
            // configured, through Spring binding
            var catalog = new TypeCatalog(bound(String.join(",", order)), jdbc, Clock.systemUTC());
            assertEquals(expected, planned(catalog), "configured " + order);
            // overridden, through JSON storage and back
            catalog.override("default", "deploy/failed", new TypeDefinition(Map.of("critical", List.of("mail")),
                    Map.of("critical", new LinkedHashSet<>(order))), "admin");
            assertEquals(expected, planned(catalog), "overridden " + order);
            catalog.clear("default", "deploy/failed");
        }
    }
}
