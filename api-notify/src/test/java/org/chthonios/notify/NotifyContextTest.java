package org.chthonios.notify;

import org.chthonios.notify.conf.NotifyDatabase;
import org.chthonios.notify.types.TypeCatalog;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class NotifyContextTest {
    @Test
    void configuredTypeLoadsFromProperties() {
        new ApplicationContextRunner()
                .withUserConfiguration(NotifyDatabase.class, TypeCatalog.class)
                .withPropertyValues(
                        "spring.datasource.notify.jdbc-url=jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1",
                        "spring.datasource.notify.username=sa",
                        "chthonios.service.notify.realms.default.types[deploy/failed].defaults.critical=im:slack-ops,sms",
                        "chthonios.service.notify.realms.default.types[deploy/failed].floors.critical=sms,im")
                .run(context -> {
                    assertNull(context.getStartupFailure());
                    var policy = context.getBean(TypeCatalog.class).find("default", "deploy/failed").orElseThrow();
                    assertEquals(java.util.Set.of("sms", "im"), policy.floor("critical"));
                    assertEquals(2, policy.defaults("critical").size());
                });
    }
}
