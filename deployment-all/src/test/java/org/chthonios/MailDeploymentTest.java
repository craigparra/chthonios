package org.chthonios;

import org.apache.camel.CamelContext;
import org.chthonios.core.sdk.MailAdapters;
import org.chthonios.mail.bus.MailRoutes;
import org.chthonios.mail.conf.MailCatalog;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.TestSocketUtils;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.util.List;

import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.junit.jupiter.api.Assertions.*;

@Tag("system")
@SpringBootTest(classes = Application.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"server.address=127.0.0.1", "chthonios.passphrase=test-only"})
@ActiveProfiles(PROFILE_IN_MEMORY)
@DirtiesContext
class MailDeploymentTest {
    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry properties) {
        int http = TestSocketUtils.findAvailableTcpPort();
        properties.add("server.port", () -> http);
        int ldap = TestSocketUtils.findAvailableTcpPort();
        properties.add("spring.ldap.embedded.port", () -> ldap);
        for (String service : List.of("iam", "iac", "datastore")) {
            properties.add("chthonios.service." + service + ".db.jdbc-url", () ->
                    "jdbc:h2:mem:mail-" + service + ";INIT=CREATE SCHEMA IF NOT EXISTS " + service
                            + "\\;SET SCHEMA " + service);
        }
    }

    @Test void defaultBundleHasNoMailConsumers(@Autowired ApplicationContext context,
                                               @Autowired CamelContext camel) {
        assertEquals(1, context.getBeansOfType(MailAdapters.class).size());
        assertEquals(1, context.getBeansOfType(MailRoutes.class).size());
        assertTrue(context.getBean(MailCatalog.class).ordered().isEmpty());
        assertTrue(camel.getRoutes().stream().noneMatch(route -> route.getRouteId().endsWith(" - Mail")));
        var mapping = context.getBean("requestMappingHandlerMapping", RequestMappingHandlerMapping.class);
        assertTrue(mapping.getHandlerMethods().keySet().stream()
                .noneMatch(info -> info.getPatternValues().contains("/mail/exchange/mail")));
    }
}
