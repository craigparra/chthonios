package org.chthonios.notify.bus;

import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.core.model.notify.TypeDefinition;
import org.chthonios.core.sdk.HttpAddresses;
import org.chthonios.notify.conf.NotifyDatabase;
import org.chthonios.notify.conf.NotifySettings;
import org.chthonios.notify.service.NotifyAccess;
import org.chthonios.notify.types.TypeCatalog;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.env.MockEnvironment;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;

class NotifyRoutesTest {
    private static final String AUDIENCE = "https://notify.test";

    /** A value whose serialization fails, as a reply that cannot be written would. */
    public static final class Unwritable {
        public String getValue() { throw new IllegalStateException("cannot write"); }
    }

    @Test
    void aReplyThatCannotBeWrittenIsUnknownNot400() throws Exception {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        new NotifyDatabase().notifyFlyway(ds);
        var type = new TypeDefinition(Map.of("critical", List.of("mail")), Map.of());
        var settings = new NotifySettings(Map.of("default", new NotifySettings.Realm(Map.of("deploy/failed", type))),
                null, Map.of(), null);
        var catalog = new TypeCatalog(settings, new JdbcTemplate(ds), Clock.systemUTC()) {
            @Override @SuppressWarnings({"unchecked", "rawtypes"})
            public Map<String, TypeDefinition> list(String realm) {
                return (Map) Map.of("deploy/failed", new Unwritable());
            }
        };
        var environment = new MockEnvironment();
        environment.setActiveProfiles("standalone");
        var routes = new NotifyRoutes(environment, new HttpAddresses(environment), null,
                new NotifyAccess(settings, AUDIENCE), null, catalog);
        var admin = new AuthenticationDetails("default", "alice", List.of(AUDIENCE), List.of("user:notify:admin"), null,
                List.of(), System.currentTimeMillis() + 60_000, null, null);

        // The request was read and acted on; only writing the reply failed, so the outcome is unknown.
        assertEquals(500, routes.execute(admin, "types", "{}".getBytes(UTF_8), "corr").status());
        // A body that cannot be read is still 400.
        assertEquals(400, routes.execute(admin, "types", "{".getBytes(UTF_8), "corr").status());
    }
}
